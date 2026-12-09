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
package org.openhab.binding.swegoncasa.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.openhab.binding.swegoncasa.internal.SwegonCasaBindingConstants.*;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.swegoncasa.internal.config.SwegonCasaConfiguration;
import org.openhab.binding.swegoncasa.internal.connection.SwegonConnector;
import org.openhab.binding.swegoncasa.internal.connection.SwegonFrameListener;
import org.openhab.binding.swegoncasa.internal.protocol.Crc16CcittFalse;
import org.openhab.binding.swegoncasa.internal.protocol.FrameExtractor;
import org.openhab.binding.swegoncasa.internal.protocol.SwegonFrame;
import org.openhab.binding.swegoncasa.internal.protocol.SwegonFrames;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.io.transport.serial.SerialPortManager;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.RefreshType;
import org.openhab.core.util.HexUtils;

/**
 * Unit tests for {@link SwegonCasaHandler} and {@link SwegonCasaActions}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class SwegonCasaHandlerTest {

    private static final ThingUID THING_UID = new ThingUID(THING_TYPE_UDP, "unit1");

    private Thing thing = mock(Thing.class);
    private ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private SerialPortManager serialPortManager = mock(SerialPortManager.class);
    private AtomicLong clock = new AtomicLong(TimeUnit.SECONDS.toNanos(100));
    private List<byte[]> sentFrames = new ArrayList<>();
    private Map<String, String> thingProperties = new HashMap<>();
    private volatile ThingStatus currentStatus = ThingStatus.UNKNOWN;
    private @Nullable SwegonCasaHandler handler;

    private final SwegonConnector fakeConnector = new SwegonConnector() {
        private boolean connected;

        @Override
        public void connect(SwegonFrameListener listener) {
            connected = true;
        }

        @Override
        public void disconnect() {
            connected = false;
        }

        @Override
        public boolean send(byte[] frame) {
            sentFrames.add(frame);
            return true;
        }

        @Override
        public boolean isConnected() {
            return connected;
        }
    };

    @BeforeEach
    void setUp() {
        when(thing.getUID()).thenReturn(THING_UID);
        when(thing.getThingTypeUID()).thenReturn(THING_TYPE_UDP);
        when(thing.getProperties()).thenAnswer(inv -> thingProperties);
        when(thing.getStatus()).thenAnswer(inv -> currentStatus);

        doAnswer(inv -> {
            ThingStatusInfo info = inv.getArgument(1);
            currentStatus = info.getStatus();
            return null;
        }).when(callback).statusUpdated(eq(thing), any(ThingStatusInfo.class));

        Map<String, Object> cfg = new HashMap<>();
        cfg.put("port", 9999);
        cfg.put("enableControl", true);
        cfg.put("throttleTime", 5);
        cfg.put("refreshInterval", 300);
        cfg.put("offlineTimeout", 60);
        when(thing.getConfiguration()).thenReturn(new Configuration(cfg));

        SwegonCasaHandler h = new SwegonCasaHandler(thing, serialPortManager, clock::get) {
            @Override
            protected SwegonConnector createConnector(SwegonCasaConfiguration config) {
                return fakeConnector;
            }
        };
        h.setCallback(callback);
        h.initialize();
        this.handler = h;
    }

    @AfterEach
    void tearDown() {
        SwegonCasaHandler h = this.handler;
        if (h != null) {
            h.dispose();
        }
    }

    private SwegonFrame frameFromHex(String hexStr) {
        byte[] raw = HexUtils.hexToBytes(hexStr.replace(" ", ""));
        FrameExtractor extractor = new FrameExtractor();
        List<SwegonFrame> out = new ArrayList<>();
        extractor.feed(raw, raw.length, out::add);
        assertEquals(1, out.size());
        return out.get(0);
    }

    private SwegonFrame frameWithCrc(String hexWithoutCrc) {
        byte[] raw = HexUtils.hexToBytes(hexWithoutCrc.replace(" ", ""));
        int crc = Crc16CcittFalse.calculate(raw, 1, raw.length - 1);
        byte[] full = new byte[raw.length + 2];
        System.arraycopy(raw, 0, full, 0, raw.length);
        full[full.length - 2] = (byte) ((crc >> 8) & 0xFF);
        full[full.length - 1] = (byte) (crc & 0xFF);
        FrameExtractor extractor = new FrameExtractor();
        List<SwegonFrame> out = new ArrayList<>();
        extractor.feed(full, full.length, out::add);
        assertEquals(1, out.size());
        return out.get(0);
    }

    @Test
    void incomingTelemetryUpdatesOnlineStatusChannelsAndProperties() {
        SwegonCasaHandler h = assertDoesNotThrow(() -> {
            assertNotNull(handler);
            return handler;
        });

        h.onFrameReceived(
                frameFromHex("CC 64 85 FD 0A 13 71 00 A0 FD 09 15 09 0A 04 FB 09 00 00 9B A8 2D 00 00 00 04 97"));

        assertEquals(ThingStatus.ONLINE, currentStatus);
        verify(callback).stateUpdated(new ChannelUID(THING_UID, CHANNEL_OUTDOOR_TEMP),
                new QuantityType<>(-3, SIUnits.CELSIUS));
        verify(callback).stateUpdated(new ChannelUID(THING_UID, CHANNEL_SUPPLY_FAN_SPEED), new DecimalType(1550));
        verify(callback).stateUpdated(new ChannelUID(THING_UID, CHANNEL_EFFICIENCY),
                new QuantityType<>(45, Units.PERCENT));

        // Firmware (0x75) and Model (0x97) update Thing properties
        h.onFrameReceived(frameFromHex("CC 64 85 FD 0A 11 75 01 A0 01 01 29 04 85 01 45 00 00 00 00 00 00 00 0B 97"));
        h.onFrameReceived(frameFromHex(
                "CC 64 85 FD 0A 18 97 02 A0 57 31 30 30 20 45 43 00 16 00 00 00 F8 F0 41 00 00 00 00 00 08 42 E5"));

        verify(thing).setProperty(PROPERTY_RC_VERSION, "1.41");
        verify(thing).setProperty(PROPERTY_FST_VERSION, "1.69");
        verify(thing).setProperty(Thing.PROPERTY_MODEL_ID, "W100 EC");

        // REFRESH re-emits cached state
        reset(callback);
        h.handleCommand(new ChannelUID(THING_UID, CHANNEL_OUTDOOR_TEMP), RefreshType.REFRESH);
        verify(callback).stateUpdated(new ChannelUID(THING_UID, CHANNEL_OUTDOOR_TEMP),
                new QuantityType<>(-3, SIUnits.CELSIUS));
    }

    @Test
    void watchdogMarksOfflineAfterTimeout() {
        SwegonCasaHandler h = handler;
        assertNotNull(h);

        h.onFrameReceived(frameFromHex("CC 64 85 FD 0A 04 6F 01 A0 01 B4 42"));
        assertEquals(ThingStatus.ONLINE, currentStatus);

        clock.addAndGet(TimeUnit.SECONDS.toNanos(61));
        h.checkLiveness();

        ArgumentCaptor<ThingStatusInfo> captor = ArgumentCaptor.forClass(ThingStatusInfo.class);
        verify(callback, atLeastOnce()).statusUpdated(eq(thing), captor.capture());
        ThingStatusInfo last = captor.getValue();
        assertEquals(ThingStatus.OFFLINE, last.getStatus());
        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, last.getStatusDetail());
    }

    @Test
    void commandsAndActionsDispatchOverBusController() {
        SwegonCasaHandler h = handler;
        assertNotNull(h);

        // Claim bus address 0x02
        h.onFrameReceived(frameWithCrc("CC 64 45 FD 0A 05 AA 00 00 02 0A"));
        assertArrayEquals(SwegonFrames.buildClaimAddress(0x02), sentFrames.get(sentFrames.size() - 1));

        // Channel commands
        h.handleCommand(new ChannelUID(THING_UID, CHANNEL_OPERATING_MODE), new StringType("AWAY"));
        h.handleCommand(new ChannelUID(THING_UID, CHANNEL_BOOST_TIMER), new QuantityType<>(30, Units.MINUTE));
        h.handleCommand(new ChannelUID(THING_UID, CHANNEL_FIREPLACE_FUNCTION), OnOffType.ON);

        // Sync clock
        LocalDateTime fixedTime = LocalDateTime.of(2026, 12, 5, 16, 35, 10); // Saturday -> weekday 5
        assertTrue(h.syncClock(fixedTime));

        // 1st token -> AWAY
        h.onFrameReceived(frameWithCrc("CC 64 45 02 0A 03 A0 00 00"));
        assertArrayEquals(
                SwegonFrames.buildSetOperatingMode(0x02,
                        org.openhab.binding.swegoncasa.internal.protocol.SwegonProtocol.OperatingMode.AWAY, 0),
                sentFrames.get(sentFrames.size() - 1));
        h.onFrameReceived(frameWithCrc("CC 64 85 02 0A 06 20 00 81 01 00 01"));
        verify(callback).stateUpdated(new ChannelUID(THING_UID, CHANNEL_OPERATING_MODE), new StringType("AWAY"));
        verify(callback).stateUpdated(new ChannelUID(THING_UID, CHANNEL_FAN_SPEED), new DecimalType(1));

        // 2nd token -> BOOST 30 min
        h.onFrameReceived(frameWithCrc("CC 64 45 02 0A 03 A0 00 00"));
        assertArrayEquals(SwegonFrames.buildSetBoost(0x02, 30), sentFrames.get(sentFrames.size() - 1));
        h.onFrameReceived(frameWithCrc("CC 64 85 02 0A 06 20 00 81 01 02 04"));

        // 3rd token -> Fireplace ON
        h.onFrameReceived(frameWithCrc("CC 64 45 02 0A 03 A0 00 00"));
        assertArrayEquals(SwegonFrames.buildSetFireplace(0x02, true), sentFrames.get(sentFrames.size() - 1));
        h.onFrameReceived(frameWithCrc("CC 64 85 02 0A 04 30 00 10 01"));

        // 4th token -> Clock sync
        h.onFrameReceived(frameWithCrc("CC 64 45 02 0A 03 A0 00 00"));
        assertArrayEquals(SwegonFrames.buildSetClock(0x02, 5, 16, 35, 10), sentFrames.get(sentFrames.size() - 1));
        h.onFrameReceived(frameWithCrc("CC 64 85 02 0A 04 54 00 0F 01"));
    }

    @Test
    void actionsDelegateToHandler() {
        SwegonCasaHandler h = handler;
        assertNotNull(h);

        SwegonCasaActions actions = new SwegonCasaActions();
        actions.setThingHandler(h);
        assertSame(h, actions.getThingHandler());

        h.onFrameReceived(frameWithCrc("CC 64 45 FD 0A 05 AA 00 00 02 0A"));
        SwegonCasaActions.setFanSpeed(actions, 5);
        h.onFrameReceived(frameWithCrc("CC 64 45 02 0A 03 A0 00 00"));
        assertArrayEquals(SwegonFrames.buildSetFanSpeed(0x02, 5), sentFrames.get(sentFrames.size() - 1));
    }

    @Test
    void activePollingPopulatesPreciseTempsAndDiagnosticVoltages() {
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("port", 9999);
        cfg.put("enableControl", true);
        cfg.put("enablePolling", true);
        cfg.put("pollInterval", 10);
        cfg.put("throttleTime", 5);
        cfg.put("refreshInterval", 300);
        cfg.put("offlineTimeout", 60);
        when(thing.getConfiguration()).thenReturn(new Configuration(cfg));

        SwegonCasaHandler prev = handler;
        if (prev != null) {
            prev.dispose();
        }
        sentFrames.clear();
        SwegonCasaHandler h = new SwegonCasaHandler(thing, serialPortManager, clock::get) {
            @Override
            protected SwegonConnector createConnector(SwegonCasaConfiguration config) {
                return fakeConnector;
            }
        };
        h.setCallback(callback);
        h.initialize();
        this.handler = h;

        // Claim 0x02, advance past 5s grace period
        h.onFrameReceived(frameWithCrc("CC 64 45 FD 0A 05 AA 00 00 02 0A"));
        clock.addAndGet(TimeUnit.SECONDS.toNanos(4));
        h.onFrameReceived(frameWithCrc("CC 64 45 02 0A 03 A0 00 00"));
        clock.addAndGet(TimeUnit.SECONDS.toNanos(2));

        // Token triggers 0x10 poll -> feed 0x10 response addressed to 0x02
        h.onFrameReceived(frameWithCrc("CC 64 45 02 0A 03 A0 00 00"));
        assertArrayEquals(SwegonFrames.buildPollTemps(0x02), sentFrames.get(sentFrames.size() - 1));
        h.onFrameReceived(frameWithCrc("CC 64 85 02 0A 13 10 00 24 00 C3 00 D2 00 BF 00 67 00 C8 00 17 00 74 00 00"));
        verify(callback).stateUpdated(new ChannelUID(THING_UID, CHANNEL_OUTDOOR_TEMP_PRECISE),
                new QuantityType<>(3.6, SIUnits.CELSIUS));

        // Next token triggers 0x11 poll -> feed 0x11 response addressed to 0x02
        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(750));
        h.onFrameReceived(frameWithCrc("CC 64 45 02 0A 03 A0 00 00"));
        assertArrayEquals(SwegonFrames.buildPollStatus(0x02), sentFrames.get(sentFrames.size() - 1));
        h.onFrameReceived(frameWithCrc(
                "CC 64 85 02 0A 18 11 01 19 00 00 00 00 00 00 00 00 02 1C 00 00 00 64 00 00 AC AA 05 01 58"));
        verify(callback).stateUpdated(new ChannelUID(THING_UID, CHANNEL_SUPPLY_24V),
                new QuantityType<>(28.1, Units.VOLT));
        verify(callback).stateUpdated(new ChannelUID(THING_UID, CHANNEL_SUPPLY_5V),
                new QuantityType<>(5.4, Units.VOLT));
    }
}
