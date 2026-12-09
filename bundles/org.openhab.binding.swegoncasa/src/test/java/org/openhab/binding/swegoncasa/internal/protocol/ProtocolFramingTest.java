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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.util.HexUtils;

/**
 * Tests for {@link Crc16CcittFalse}, {@link FrameExtractor}, {@link PduBuilder}, and {@link SwegonFrames}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class ProtocolFramingTest {

    static byte[] withCrc(String hexWithoutCrc) {
        byte[] raw = HexUtils.hexToBytes(hexWithoutCrc.replace(" ", ""));
        int crc = Crc16CcittFalse.calculate(raw, 1, raw.length - 1);
        byte[] out = Arrays.copyOf(raw, raw.length + 2);
        out[out.length - 2] = (byte) ((crc >> 8) & 0xFF);
        out[out.length - 1] = (byte) (crc & 0xFF);
        return out;
    }

    static byte[] hex(String s) {
        return HexUtils.hexToBytes(s.replace(" ", ""));
    }

    @Test
    void crcMatchesCapturedMsg21() {
        byte[] pkt = hex("CC 64 85 FD 0A 0B 21 01 A0 01 00 00 03 0A 04 00 00 8C 17");
        int crc = Crc16CcittFalse.calculate(pkt, 1, pkt.length - 3);
        assertEquals(0x8C17, crc);
    }

    @Test
    void extractorHandlesConcatenatedUdpDatagram() {
        byte[] pkt1 = hex("CC 64 85 FD 0A 04 6F 01 A0 01 B4 42");
        byte[] pkt2 = hex("CC 64 85 FD 0A 09 79 01 A0 02 07 02 F1 00 32 23 AE");
        byte[] combined = new byte[pkt1.length + pkt2.length];
        System.arraycopy(pkt1, 0, combined, 0, pkt1.length);
        System.arraycopy(pkt2, 0, combined, pkt1.length, pkt2.length);

        FrameExtractor extractor = new FrameExtractor();
        List<SwegonFrame> frames = new ArrayList<>();
        extractor.feed(combined, combined.length, frames::add);

        assertEquals(2, frames.size());
        assertEquals(SwegonProtocol.MSG_WEEKLY_CLOCK, frames.get(0).getMsgType());
        assertEquals(SwegonProtocol.MSG_PREHEATING, frames.get(1).getMsgType());
    }

    @Test
    void extractorHandlesByteByByteSerialStreamWithLeadingGarbageAndBadCrc() {
        byte[] garbage = hex("00 FF CC 01 02");
        byte[] badCrc = hex("CC 64 85 FD 0A 04 6F 01 A0 01 00 00");
        byte[] good = hex("CC 64 85 FD 0A 0B 21 01 A0 01 00 00 03 0A 04 00 00 8C 17");

        byte[] stream = new byte[garbage.length + badCrc.length + good.length];
        System.arraycopy(garbage, 0, stream, 0, garbage.length);
        System.arraycopy(badCrc, 0, stream, garbage.length, badCrc.length);
        System.arraycopy(good, 0, stream, garbage.length + badCrc.length, good.length);

        FrameExtractor extractor = new FrameExtractor();
        List<SwegonFrame> frames = new ArrayList<>();
        byte[] one = new byte[1];
        for (byte b : stream) {
            one[0] = b;
            extractor.feed(one, 1, frames::add);
        }

        assertEquals(1, frames.size());
        assertEquals(SwegonProtocol.MSG_MODE_FAN, frames.get(0).getMsgType());
        assertEquals(3, frames.get(0).getPayloadUnsigned(3) & 0x0F);
    }

    @Test
    void frameBuildersMatchCapturedPackets() {
        byte[] claim = SwegonFrames.buildClaimAddress(0x01);
        assertArrayEquals(withCrc("CC 64 85 0A 01 04 AA 00 00 01"), claim);

        byte[] release = SwegonFrames.buildTokenRelease(0x01);
        assertArrayEquals(withCrc("CC 64 85 0A 01 04 A0 00 00 00"), release);

        byte[] pollTemps = SwegonFrames.buildPollTemps(0x01);
        assertArrayEquals(hex("CC 64 45 0A 01 03 10 00 FF FD BC"), pollTemps);

        byte[] pollStatus = SwegonFrames.buildPollStatus(0x01);
        assertArrayEquals(hex("CC 64 45 0A 01 03 11 00 FF CA 8C"), pollStatus);

        byte[] setSpeed = SwegonFrames.buildSetFanSpeed(0x01, 3);
        assertArrayEquals(withCrc("CC 64 45 0A 01 0B 20 00 2C 01 01 01 03 00 00 00 00"), setSpeed);

        byte[] clock = SwegonFrames.buildSetClock(0x02, 5, 16, 35, 10);
        assertArrayEquals(withCrc("CC 64 45 0A 02 07 54 00 0F 05 10 23 0A"), clock);

        byte[] fireplaceOn = SwegonFrames.buildSetFireplace(0x02, true);
        assertArrayEquals(withCrc("CC 64 45 0A 02 08 30 00 10 00 00 00 00 02"), fireplaceOn);

        byte[] fireplaceOff = SwegonFrames.buildSetFireplace(0x02, false);
        assertArrayEquals(withCrc("CC 64 45 0A 02 08 30 00 10 00 00 00 00 01"), fireplaceOff);

        assertThrows(IllegalArgumentException.class, () -> SwegonFrames.buildSetFanSpeed(0x01, 0));
        assertThrows(IllegalArgumentException.class, () -> SwegonFrames.buildSetFanSpeed(0x01, 6));
        assertThrows(IllegalArgumentException.class, () -> SwegonFrames.buildSetBoost(0x01, 241));
    }

    @Test
    void pduBuilderAutoFlagBitmaskMatchesBoostCapture() {
        byte[] boostPdu = new PduBuilder(SwegonProtocol.CTRL_REQUEST, SwegonProtocol.ADDR_UNIT, 0x01,
                SwegonProtocol.MSG_SET_MODE_FAN).withBank(SwegonProtocol.BANK_USER).withPayloadSize(8)
                .setByte(SwegonProtocol.MODE_FAN_SPEED, 3)
                .setField(SwegonProtocol.MODE_FAN_OPERATING_MODE, SwegonProtocol.OperatingMode.BOOST.getCode())
                .setField(SwegonProtocol.MODE_FAN_BOOST_TIMER, 30).build();

        assertArrayEquals(withCrc("CC 64 45 0A 01 0B 20 00 81 02 00 00 03 00 00 00 1E"), boostPdu);
    }
}
