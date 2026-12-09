/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.binding.swegoncasa.internal.protocol;

import static org.junit.jupiter.api.Assertions.*;
import static org.openhab.binding.swegoncasa.internal.protocol.ProtocolFramingTest.withCrc;
import static org.openhab.binding.swegoncasa.internal.protocol.SwegonProtocol.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link BusController}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class BusControllerTest {

    private SwegonFrame parse(byte[] raw) {
        FrameExtractor extractor = new FrameExtractor();
        List<SwegonFrame> out = new ArrayList<>();
        extractor.feed(raw, raw.length, out::add);
        assertEquals(1, out.size());
        return out.get(0);
    }

    @Test
    void disabledControllerNeverTransmitsOrClaims() {
        List<byte[]> sent = new ArrayList<>();
        BusController bus = new BusController(false, f -> {
            sent.add(f);
            return true;
        }, null);

        assertFalse(bus.enqueue(new PendingCommand("setFanSpeed=4", a -> SwegonFrames.buildSetFanSpeed(a, 4),
                MSG_SET_MODE_FAN, FLAG_FAN_SPEED)));
        bus.onFrame(parse(withCrc("CC 64 45 FD 0A 05 AA 00 00 02 0A")));

        assertNull(bus.getBusAddress());
        assertTrue(sent.isEmpty());
    }

    @Test
    void fullClaimSendAckAndTokenReleaseHandshake() {
        List<byte[]> sent = new ArrayList<>();
        AtomicInteger confirmedMode = new AtomicInteger(-1);
        AtomicInteger confirmedSpeed = new AtomicInteger(-1);
        AtomicLong clock = new AtomicLong(1_000_000L);

        BusController bus = new BusController(true, f -> {
            sent.add(f);
            return true;
        }, (mode, speed) -> {
            confirmedMode.set(mode);
            confirmedSpeed.set(speed);
        }, clock::get, BusController.DEFAULT_TOKEN_TIMEOUT_NANOS);

        // 1. 0xAA beacon offering address 0x02 -> claim 0x02
        bus.onFrame(parse(withCrc("CC 64 45 FD 0A 05 AA 00 00 02 0A")));
        assertEquals(0x02, bus.getBusAddress());
        assertArrayEquals(SwegonFrames.buildClaimAddress(0x02), sent.get(sent.size() - 1));

        // 2. Enqueue setFanSpeed=4 and receive 0xA0 token grant -> sends 0x20 write
        assertTrue(bus.enqueue(new PendingCommand("setFanSpeed=4", a -> SwegonFrames.buildSetFanSpeed(a, 4),
                MSG_SET_MODE_FAN, FLAG_FAN_SPEED)));
        bus.onFrame(parse(withCrc("CC 64 45 02 0A 03 A0 00 00")));
        assertArrayEquals(SwegonFrames.buildSetFanSpeed(0x02, 4), sent.get(sent.size() - 1));

        // 3. Unit ACKs 0x20 -> clears command and invokes callback
        bus.onFrame(parse(withCrc("CC 64 85 02 0A 06 20 00 2C 01 01 04")));
        assertEquals(0, bus.getPendingCommandCount());
        assertEquals(1, confirmedMode.get());
        assertEquals(4, confirmedSpeed.get());

        // 4. Next 0xA0 token grant with idle queue -> sends token release
        bus.onFrame(parse(withCrc("CC 64 45 02 0A 03 A0 00 00")));
        assertArrayEquals(SwegonFrames.buildTokenRelease(0x02), sent.get(sent.size() - 1));
    }

    @Test
    void retriesExhaustedAndTokenTimeoutRecovery() {
        List<byte[]> sent = new ArrayList<>();
        AtomicLong clock = new AtomicLong(1_000_000L);

        BusController bus = new BusController(true, f -> {
            sent.add(f);
            return true;
        }, null, clock::get, TimeUnit.SECONDS.toNanos(5));

        bus.onFrame(parse(withCrc("CC 64 45 FD 0A 05 AA 00 00 02 0A")));
        assertEquals(0x02, bus.getBusAddress());

        bus.enqueue(new PendingCommand("setFireplace=ON", a -> SwegonFrames.buildSetFireplace(a, true),
                MSG_SET_FIREPLACE, FLAG_FIREPLACE_ACTIVE));

        // 3 token grants without ACK -> 3 transmit attempts
        for (int i = 0; i < 3; i++) {
            bus.onFrame(parse(withCrc("CC 64 45 02 0A 03 A0 00 00")));
            assertArrayEquals(SwegonFrames.buildSetFireplace(0x02, true), sent.get(sent.size() - 1));
        }

        // 4th token grant drops exhausted command and sends token release
        bus.onFrame(parse(withCrc("CC 64 45 02 0A 03 A0 00 00")));
        assertEquals(0, bus.getPendingCommandCount());
        assertArrayEquals(SwegonFrames.buildTokenRelease(0x02), sent.get(sent.size() - 1));

        // Advance clock past 5s timeout -> next beacon re-claims new address 0x03
        clock.addAndGet(TimeUnit.SECONDS.toNanos(6));
        bus.onFrame(parse(withCrc("CC 64 45 FD 0A 05 AA 00 00 03 0A")));
        assertEquals(0x03, bus.getBusAddress());
        assertArrayEquals(SwegonFrames.buildClaimAddress(0x03), sent.get(sent.size() - 1));
    }

    @Test
    void activePollingAlternatesAndRespectsGraceIntervalPreemptionAndExternalPoller() {
        List<byte[]> sent = new ArrayList<>();
        AtomicLong clock = new AtomicLong(TimeUnit.SECONDS.toNanos(100));

        BusController bus = new BusController(true, true, TimeUnit.SECONDS.toNanos(10), f -> {
            sent.add(f);
            return true;
        }, null, clock::get, BusController.DEFAULT_TOKEN_TIMEOUT_NANOS);

        // Claim 0x02
        bus.onFrame(parse(withCrc("CC 64 45 FD 0A 05 AA 00 00 02 0A")));
        assertEquals(0x02, bus.getBusAddress());

        // During 5s startup grace period -> sends tokenRelease (no poll yet)
        clock.addAndGet(TimeUnit.SECONDS.toNanos(2));
        bus.onFrame(parse(withCrc("CC 64 45 02 0A 03 A0 00 00")));
        assertArrayEquals(SwegonFrames.buildTokenRelease(0x02), sent.get(sent.size() - 1));

        // After grace period -> 1st token sends 0x10 poll, 2nd token sends 0x11 poll, 3rd sends tokenRelease
        clock.addAndGet(TimeUnit.SECONDS.toNanos(4));
        bus.onFrame(parse(withCrc("CC 64 45 02 0A 03 A0 00 00")));
        assertArrayEquals(SwegonFrames.buildPollTemps(0x02), sent.get(sent.size() - 1));

        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(750));
        bus.onFrame(parse(withCrc("CC 64 45 02 0A 03 A0 00 00")));
        assertArrayEquals(SwegonFrames.buildPollStatus(0x02), sent.get(sent.size() - 1));

        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(750));
        bus.onFrame(parse(withCrc("CC 64 45 02 0A 03 A0 00 00")));
        assertArrayEquals(SwegonFrames.buildTokenRelease(0x02), sent.get(sent.size() - 1));

        // After 10s pollInterval, a queued write command preempts polling
        clock.addAndGet(TimeUnit.SECONDS.toNanos(4));
        bus.onFrame(parse(withCrc("CC 64 45 02 0A 03 A0 00 00"))); // keep token alive
        clock.addAndGet(TimeUnit.SECONDS.toNanos(4));
        bus.onFrame(parse(withCrc("CC 64 45 02 0A 03 A0 00 00"))); // keep token alive
        clock.addAndGet(TimeUnit.SECONDS.toNanos(3));
        bus.enqueue(new PendingCommand("setFireplace=ON", a -> SwegonFrames.buildSetFireplace(a, true),
                MSG_SET_FIREPLACE, FLAG_FIREPLACE_ACTIVE));
        bus.onFrame(parse(withCrc("CC 64 45 02 0A 03 A0 00 00")));
        assertArrayEquals(SwegonFrames.buildSetFireplace(0x02, true), sent.get(sent.size() - 1));

        // A 0x10 poll response to 0x02 whose payload[0] == 0x01 must NOT falsely ACK the pending command
        bus.onFrame(parse(withCrc("CC 64 85 02 0A 13 10 00 24 01 C3 00 D2 00 BF 00 67 00 C8 00 17 00 74 00 00")));
        assertEquals(1, bus.getPendingCommandCount());

        // Real ACK clears pending command
        bus.onFrame(parse(withCrc("CC 64 85 02 0A 04 30 00 10 01")));
        assertEquals(0, bus.getPendingCommandCount());

        // External poller (Modbus gateway at 0x01) detected -> suppresses active polling for 30s
        bus.onFrame(parse(withCrc("CC 64 85 01 0A 13 10 00 24 00 C3 00 D2 00 BF 00 67 00 C8 00 17 00 74 00 00")));
        clock.addAndGet(TimeUnit.SECONDS.toNanos(1));
        bus.onFrame(parse(withCrc("CC 64 45 02 0A 03 A0 00 00")));
        assertArrayEquals(SwegonFrames.buildTokenRelease(0x02), sent.get(sent.size() - 1));

        // Keep token alive past 30s external poller silence -> active polling resumes
        for (int i = 0; i < 10; i++) {
            clock.addAndGet(TimeUnit.SECONDS.toNanos(3));
            bus.onFrame(parse(withCrc("CC 64 45 02 0A 03 A0 00 00")));
        }
        assertArrayEquals(SwegonFrames.buildPollTemps(0x02), sent.get(sent.size() - 1));
    }
}
