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
import static org.openhab.binding.swegoncasa.internal.protocol.ProtocolFramingTest.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link MessageDecoder} using real captured Swegon Casa W100 frames.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class MessageDecoderTest {

    private @Nullable Map<String, Object> decodePacket(byte[] raw) {
        FrameExtractor extractor = new FrameExtractor();
        List<SwegonFrame> frames = new ArrayList<>();
        extractor.feed(raw, raw.length, frames::add);
        assertEquals(1, frames.size(), "Expected exactly one valid frame");
        return MessageDecoder.decode(frames.get(0));
    }

    @Test
    void decodeMsg10PreciseTemps() {
        Map<String, Object> v = decodePacket(
                withCrc("CC 64 85 01 0A 13 10 00 24 00 C3 00 D2 00 BF 00 67 00 C8 00 17 00 74 00 00"));
        assertNotNull(v);
        assertEquals(3.6, v.get("outdoorTempPrecise"));
        assertEquals(19.5, v.get("supplyTempPrecise"));
        assertEquals(21.0, v.get("extractTempPrecise"));
        assertEquals(19.1, v.get("supplyTempHeatedPrecise"));
        assertEquals(10.3, v.get("t5Precise"));
        assertEquals(20.0, v.get("t6Precise"));
        assertEquals(2.3, v.get("t7Precise"));
        assertEquals(11.6, v.get("t8Precise"));
    }

    @Test
    void decodeMsg11VoltagesAndDccTemp() {
        Map<String, Object> v = decodePacket(
                withCrc("CC 64 85 01 0A 18 11 01 19 00 00 00 00 00 00 00 00 02 1C 00 00 00 64 00 00 AC AA 05 01 58"));
        assertNotNull(v);
        assertEquals(28.1, v.get("supply24V"));
        assertEquals(5.4, v.get("supply5V"));
        assertEquals(100, v.get("dccTemp"));
    }

    @Test
    void decodeMsg21ModeAndFan() {
        Map<String, Object> v = decodePacket(hex("CC 64 85 FD 0A 0B 21 01 A0 01 00 00 03 0A 04 00 00 8C 17"));
        assertNotNull(v);
        assertEquals(1, v.get("operatingMode"));
        assertEquals(0, v.get("unitState"));
        assertEquals(0, v.get("displayMode"));
        assertEquals(3, v.get("fanSpeed"));
        assertEquals(0, v.get("boostTimer"));
    }

    @Test
    void decodeMsg23And25FanSpeedCurves() {
        Map<String, Object> v23 = decodePacket(hex("CC 64 85 FD 0A 08 23 01 A0 32 3A 46 55 64 CE 81"));
        Map<String, Object> v25 = decodePacket(hex("CC 64 85 FD 0A 08 25 01 A0 32 3C 46 55 64 69 D3"));
        assertNotNull(v23);
        assertNotNull(v25);
        assertEquals("50,58,70,85,100", v23.get("supplyFanSpeedSteps"));
        assertEquals("50,60,70,85,100", v25.get("extractFanSpeedSteps"));
    }

    @Test
    void decodeMsg33And37() {
        Map<String, Object> v33 = decodePacket(hex("CC 64 85 FD 0A 0B 33 01 A0 0A 02 00 00 00 01 01 00 91 6D"));
        Map<String, Object> v37 = decodePacket(hex("CC 64 85 FD 0A 0B 37 01 A0 02 3C 02 02 0A 32 00 00 BD 59"));
        assertNotNull(v33);
        assertNotNull(v37);
        assertEquals(true, v33.get("boostEnabled"));
        assertEquals(true, v37.get("clockEnabled"));
    }

    @Test
    void decodeMsg3DSummerCoolingBankFiltering() {
        assertNull(decodePacket(hex("CC 64 85 FD 0A 0A 3D 00 A0 00 15 0D 01 00 0F 19 0D B5")));

        Map<String, Object> v = decodePacket(hex("CC 64 85 FD 0A 0A 3D 01 A0 00 15 0D 01 00 0F 19 E6 96"));
        assertNotNull(v);
        assertEquals(21, v.get("summerCoolingSetpoint"));
        assertEquals(13, v.get("summerCoolingOutdoorLimit"));
        assertEquals(1, v.get("summerCoolingIndoorLimit"));
    }

    @Test
    void decodeMsg4DReheatingBankFiltering() {
        assertNull(decodePacket(hex("CC 64 85 FD 0A 0E 4D 00 A0 00 AA 00 00 01 01 FF 00 96 01 18 65 98")));

        Map<String, Object> v = decodePacket(hex("CC 64 85 FD 0A 0E 4D 01 A0 00 AA 03 00 02 01 FF 00 96 01 18 D5 3D"));
        assertNotNull(v);
        assertEquals(17.0, v.get("reheatingSetpoint"));
        assertEquals(true, v.get("reheatingEnabled"));
    }

    @Test
    void decodeMsg51ServiceConfig() {
        Map<String, Object> v = decodePacket(hex("CC 64 85 FD 0A 0B 51 01 A0 06 05 02 32 03 1E FF 3C 27 30"));
        assertNotNull(v);
        assertEquals(6, v.get("serviceReminderIntervalMonths"));
        assertEquals(0xFF, v.get("sensorFaultMask"));
    }

    @Test
    void decodeMsg55UnitClock() {
        Map<String, Object> v = decodePacket(withCrc("CC 64 85 FD 0A 07 55 00 A0 03 12 0A 0B"));
        assertNotNull(v);
        assertEquals(3, v.get("unitWeekday"));
        assertEquals("18:10:11", v.get("unitTime"));
    }

    @Test
    void decodeMsg6FWeeklyClock() {
        Map<String, Object> v = decodePacket(hex("CC 64 85 FD 0A 04 6F 01 A0 01 B4 42"));
        assertNotNull(v);
        assertEquals(true, v.get("weeklyClockEnabled"));
    }

    @Test
    void decodeMsg71LiveTelemetryWithNegativeTemps() {
        Map<String, Object> v = decodePacket(
                hex("CC 64 85 FD 0A 13 71 00 A0 FD 09 15 09 0A 04 FB 09 00 00 9B A8 2D 00 00 00 04 97"));
        assertNotNull(v);
        assertEquals(-3, v.get("outdoorTemp"));
        assertEquals(9, v.get("supplyTemp"));
        assertEquals(21, v.get("extractTemp"));
        assertEquals(9, v.get("supplyTempHeated"));
        assertEquals(10, v.get("t5"));
        assertEquals(4, v.get("t6"));
        assertEquals(-5, v.get("t7"));
        assertEquals(9, v.get("exhaustTemp"));
        assertEquals(0, v.get("co2"));
        assertEquals(0, v.get("humidity"));
        assertEquals(1550, v.get("supplyFanSpeed"));
        assertEquals(1680, v.get("extractFanSpeed"));
        assertEquals(45, v.get("efficiency"));
        assertEquals(50, v.get("calcSupplyEfficiency"));
        assertEquals(50, v.get("calcExtractEfficiency"));
    }

    @Test
    void decodeMsg73LiveStatusAndTimedBoost() {
        Map<String, Object> v1 = decodePacket(
                withCrc("CC 64 85 FD 0A 18 73 00 A0 90 00 14 00 21 00 0A 00 00 01 E3 00 02 02 01 01 00 00 00 40 07"));
        assertNotNull(v1);
        assertEquals(true, v1.get("preheatingState"));
        assertEquals(true, v1.get("reheatingState"));
        assertEquals(false, v1.get("bypassState"));
        assertEquals(false, v1.get("efficiencyAlarm"));
        assertEquals(2, v1.get("supplyFanVirtualSpeed"));
        assertEquals(2, v1.get("extractFanVirtualSpeed"));
        assertEquals(1, v1.get("unitStatus"));
        assertEquals(false, v1.get("boostActive"));
        assertEquals(0, v1.get("boostTimeRemaining"));

        Map<String, Object> v2 = decodePacket(
                withCrc("CC 64 85 FD 0A 18 73 00 A0 00 00 14 00 21 1E 0A 00 00 00 00 00 04 04 02 00 00 00 00 20 07"));
        assertNotNull(v2);
        assertEquals(true, v2.get("boostActive"));
        assertEquals(30, v2.get("boostTimeRemaining"));
        assertEquals(4, v2.get("supplyFanVirtualSpeed"));
        assertEquals(4, v2.get("extractFanVirtualSpeed"));
        assertEquals(2, v2.get("unitStatus"));
    }

    @Test
    void decodeMsg75FirmwareVersions() {
        Map<String, Object> v = decodePacket(
                hex("CC 64 85 FD 0A 11 75 01 A0 01 01 29 04 85 01 45 00 00 00 00 00 00 00 0B 97"));
        assertNotNull(v);
        assertEquals("1.41", v.get("rcVersion"));
        assertEquals("1.69", v.get("fstVersion"));
    }

    @Test
    void decodeMsg79PreheatingNegativeTemp() {
        Map<String, Object> v = decodePacket(hex("CC 64 85 FD 0A 09 79 01 A0 02 07 02 F1 00 32 23 AE"));
        assertNotNull(v);
        assertEquals(-15, v.get("preheatingSetpoint"));
    }

    @Test
    void decodeMsg81TempLimits() {
        Map<String, Object> v = decodePacket(hex("CC 64 85 FD 0A 07 81 01 A0 0D 14 12 19 9D 17"));
        assertNotNull(v);
        assertEquals(13, v.get("supplyTempMin"));
        assertEquals(20, v.get("supplyTempMax"));
        assertEquals(18, v.get("roomTempMin"));
        assertEquals(25, v.get("roomTempMax"));
    }

    @Test
    void decodeMsg87ServiceReminder() {
        Map<String, Object> v = decodePacket(hex("CC 64 85 FD 0A 0B 87 01 A0 01 02 00 00 00 00 00 00 64 69"));
        assertNotNull(v);
        assertEquals(true, v.get("serviceReminderEnabled"));
    }

    @Test
    void decodeMsg97UnitModel() {
        Map<String, Object> v = decodePacket(
                hex("CC 64 85 FD 0A 18 97 02 A0 57 31 30 30 20 45 43 00 16 00 00 00 F8 F0 41 00 00 00 00 00 08 42 E5"));
        assertNotNull(v);
        assertEquals("W100 EC", v.get("unitModel"));
    }

    @Test
    void decodeMsgA3ProfileFanSpeeds() {
        Map<String, Object> v = decodePacket(hex("CC 64 85 FD 0A 09 A3 01 A0 01 03 05 03 03 03 97 7B"));
        assertNotNull(v);
        assertEquals(1, v.get("awayFanSpeed"));
        assertEquals(3, v.get("homeFanSpeed"));
        assertEquals(5, v.get("boostFanSpeed"));
    }
}
