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

import static org.openhab.binding.swegoncasa.internal.protocol.SwegonProtocol.*;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Pure decoders for all supported Swegon Casa RS-485 broadcast and poll-response message types.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public final class MessageDecoder {

    private MessageDecoder() {
    }

    /**
     * Decodes a CRC-verified frame into a map of named values, or {@code null} if the frame type/bank is unsupported.
     */
    public static @Nullable Map<String, Object> decode(SwegonFrame frame) {
        if (frame.isPollResponse()) {
            return switch (frame.getMsgType()) {
                case MSG_POLL_TEMPS -> parseMsg10(frame.getRawBody());
                case MSG_POLL_STATUS -> parseMsg11(frame.getRawBody());
                default -> null;
            };
        }
        if (frame.isBroadcast()) {
            return decodeBroadcast(frame.getMsgType(), frame.getBank(), frame.getPayload());
        }
        return null;
    }

    public static @Nullable Map<String, Object> decodeBroadcast(int msgType, int bank, byte[] data) {
        return switch (msgType) {
            case MSG_MODE_FAN -> parseMsg21(data);
            case MSG_SUPPLY_FAN_CURVE -> parseMsg23(data);
            case MSG_EXTRACT_FAN_CURVE -> parseMsg25(data);
            case MSG_BOOST_CONFIG -> parseMsg33(data);
            case MSG_CLOCK_CONFIG -> parseMsg37(data);
            case MSG_SUMMER_COOLING -> bank == BANK_CONFIG ? parseMsg3D(data) : null;
            case MSG_REHEATING -> bank == BANK_CONFIG ? parseMsg4D(data) : null;
            case MSG_SERVICE_CONFIG -> parseMsg51(data);
            case MSG_UNIT_CLOCK -> parseMsg55(data);
            case MSG_WEEKLY_CLOCK -> parseMsg6F(data);
            case MSG_LIVE_TELEMETRY -> parseMsg71(data);
            case MSG_LIVE_STATUS -> parseMsg73(data);
            case MSG_FIRMWARE_VERSION -> parseMsg75(data);
            case MSG_PREHEATING -> parseMsg79(data);
            case MSG_TEMP_LIMITS -> parseMsg81(data);
            case MSG_SERVICE_REMINDER -> parseMsg87(data);
            case MSG_UNIT_MODEL -> parseMsg97(data);
            case MSG_PROFILE_FAN_SPEEDS -> parseMsgA3(data);
            default -> null;
        };
    }

    private static Map<String, Object> parseMsg10(byte[] data) {
        if (data.length < 16) {
            return Map.of();
        }
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("outdoorTempPrecise", readInt16BE(data, 0) / 10.0);
        values.put("supplyTempPrecise", readInt16BE(data, 2) / 10.0);
        values.put("extractTempPrecise", readInt16BE(data, 4) / 10.0);
        values.put("supplyTempHeatedPrecise", readInt16BE(data, 6) / 10.0);
        values.put("t5Precise", readInt16BE(data, 8) / 10.0);
        values.put("t6Precise", readInt16BE(data, 10) / 10.0);
        values.put("t7Precise", readInt16BE(data, 12) / 10.0);
        values.put("t8Precise", readInt16BE(data, 14) / 10.0);
        return values;
    }

    private static Map<String, Object> parseMsg11(byte[] data) {
        if (data.length < 23) {
            return Map.of();
        }
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("supply24V", readUInt16BE(data, 0) / 10.0);
        values.put("supply5V", readUInt16BE(data, 10) / 100.0);
        values.put("dccTemp", (int) readInt16BE(data, 14));
        return values;
    }

    private static Map<String, Object> parseMsg21(byte[] data) {
        if (data.length < 8) {
            return Map.of();
        }
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("operatingMode", data[0] & 0xFF);
        values.put("unitState", data[1] & 0xFF);
        values.put("displayMode", data[2] & 0xFF);
        values.put("fanSpeed", data[3] & 0x0F);
        values.put("boostTimer", data[7] & 0xFF);
        return values;
    }

    private static Map<String, Object> parseMsg23(byte[] data) {
        if (data.length < 5) {
            return Map.of();
        }
        return Map.of("supplyFanSpeedSteps", formatUnsignedCsv(data, 5));
    }

    private static Map<String, Object> parseMsg25(byte[] data) {
        if (data.length < 5) {
            return Map.of();
        }
        return Map.of("extractFanSpeedSteps", formatUnsignedCsv(data, 5));
    }

    private static Map<String, Object> parseMsg33(byte[] data) {
        if (data.length < 2) {
            return Map.of();
        }
        return Map.of("boostEnabled", (data[1] & 0xFF) == 0x02);
    }

    private static Map<String, Object> parseMsg37(byte[] data) {
        if (data.length < 3) {
            return Map.of();
        }
        return Map.of("clockEnabled", (data[2] & 0xFF) == 0x02);
    }

    private static Map<String, Object> parseMsg3D(byte[] data) {
        if (data.length < 4) {
            return Map.of();
        }
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("summerCoolingSetpoint", data[1] & 0xFF);
        values.put("summerCoolingOutdoorLimit", data[2] & 0xFF);
        values.put("summerCoolingIndoorLimit", data[3] & 0xFF);
        return values;
    }

    private static Map<String, Object> parseMsg4D(byte[] data) {
        if (data.length < 3) {
            return Map.of();
        }
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("reheatingSetpoint", readUInt16BE(data, 0) / 10.0);
        values.put("reheatingEnabled", (data[2] & 0xFF) > 0);
        return values;
    }

    private static Map<String, Object> parseMsg51(byte[] data) {
        if (data.length < 7) {
            return Map.of();
        }
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("serviceReminderIntervalMonths", data[0] & 0xFF);
        values.put("sensorFaultMask", data[6] & 0xFF);
        return values;
    }

    private static Map<String, Object> parseMsg55(byte[] data) {
        if (data.length < 4) {
            return Map.of();
        }
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("unitWeekday", data[0] & 0xFF);
        values.put("unitTime", String.format("%02d:%02d:%02d", data[1] & 0xFF, data[2] & 0xFF, data[3] & 0xFF));
        return values;
    }

    private static Map<String, Object> parseMsg6F(byte[] data) {
        if (data.length < 1) {
            return Map.of();
        }
        return Map.of("weeklyClockEnabled", (data[0] & 0xFF) > 0);
    }

    private static Map<String, Object> parseMsg71(byte[] data) {
        if (data.length < 13) {
            return Map.of();
        }
        int outdoorTemp = data[0];
        int supplyTemp = data[1];
        int extractTemp = data[2];
        int exhaustTemp = data[7];

        int calcSupplyEfficiency = 100;
        int calcExtractEfficiency = 100;
        if (extractTemp - outdoorTemp != 0) {
            calcSupplyEfficiency = (int) Math
                    .round(((double) (supplyTemp - outdoorTemp) / (extractTemp - outdoorTemp)) * 100.0);
            calcExtractEfficiency = (int) Math
                    .round(((double) (extractTemp - exhaustTemp) / (extractTemp - outdoorTemp)) * 100.0);
        }
        calcSupplyEfficiency = Math.max(0, Math.min(calcSupplyEfficiency, 100));
        calcExtractEfficiency = Math.max(0, Math.min(calcExtractEfficiency, 100));

        Map<String, Object> values = new LinkedHashMap<>();
        values.put("outdoorTemp", outdoorTemp);
        values.put("supplyTemp", supplyTemp);
        values.put("extractTemp", extractTemp);
        values.put("supplyTempHeated", (int) data[3]);
        values.put("t5", (int) data[4]);
        values.put("t6", (int) data[5]);
        values.put("t7", (int) data[6]);
        values.put("exhaustTemp", exhaustTemp);
        values.put("co2", data[8] & 0xFF);
        values.put("humidity", data[9] & 0xFF);
        values.put("supplyFanSpeed", (data[10] & 0xFF) * 10);
        values.put("extractFanSpeed", (data[11] & 0xFF) * 10);
        values.put("efficiency", data[12] & 0xFF);
        values.put("calcSupplyEfficiency", calcSupplyEfficiency);
        values.put("calcExtractEfficiency", calcExtractEfficiency);
        return values;
    }

    private static Map<String, Object> parseMsg73(byte[] data) {
        if (data.length < 15) {
            return Map.of();
        }
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("heatingState", (data[0] & 0x01) != 0);
        values.put("coolingState", (data[0] & 0x02) != 0);
        values.put("bypassState", (data[0] & 0x04) != 0);
        values.put("freezeProtectionState", (data[0] & 0x08) != 0);
        values.put("preheatingState", (data[0] & 0x10) != 0);
        values.put("chillingState", (data[0] & 0x20) != 0);
        values.put("preheaterOverheatState", (data[0] & 0x40) != 0);
        values.put("reheatingState", (data[0] & 0x80) != 0);

        values.put("fireplaceFunctionState", (data[1] & 0x01) != 0);
        values.put("underpressureCompensationState", (data[1] & 0x02) != 0);
        values.put("externalBoostState", (data[1] & 0x04) != 0);
        values.put("humidityBoostState", (data[1] & 0x08) != 0);
        values.put("co2BoostState", (data[1] & 0x10) != 0);
        values.put("defrostingState", (data[1] & 0x20) != 0);
        values.put("defrostStarterMode", (data[1] & 0x40) != 0);
        values.put("tfStopState", (data[1] & 0x80) != 0);

        values.put("externalBoostFunctionState", (data[3] & 0x04) != 0);
        values.put("externalFireplaceFunctionState", (data[3] & 0x08) != 0);
        values.put("filterGuardStatus", (data[3] & 0x10) != 0);
        values.put("irFreezeProtectionStatus", (data[3] & 0x20) != 0);
        values.put("emergencyStopState", (data[3] & 0x80) != 0);

        values.put("boostActive", data.length > 19 && (data[19] & 0x20) != 0);
        values.put("boostTimeRemaining", data[5] & 0xFF);

        values.put("reheatingFreezingAlarm", (data[7] & 0x01) != 0);
        values.put("reheatingOverheatAlarm", (data[7] & 0x02) != 0);
        values.put("irSensorFailure", (data[7] & 0x04) != 0);
        values.put("supplyFanFailure", (data[7] & 0x08) != 0);
        values.put("extractFanFailure", (data[7] & 0x10) != 0);
        values.put("temperatureDeviationFailure", (data[7] & 0x20) != 0);

        values.put("efficiencyAlarm", (data[8] & 0x01) != 0);
        values.put("filterGuardAlarm", (data[8] & 0x02) != 0);
        values.put("serviceReminder", (data[8] & 0x04) != 0);
        values.put("temperatureFailure", (data[8] & 0x08) != 0);

        values.put("afterheatingSetpointSupplyAirRegulated", data[10] & 0xFF);
        values.put("afterheatingSetpointRoomRegulated", data[11] & 0xFF);
        values.put("supplyFanVirtualSpeed", data[12] & 0xFF);
        values.put("extractFanVirtualSpeed", data[13] & 0xFF);
        values.put("unitStatus", data[14] & 0xFF);
        return values;
    }

    private static Map<String, Object> parseMsg75(byte[] data) {
        if (data.length < 7) {
            return Map.of();
        }
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("rcVersion", (data[1] & 0xFF) + "." + (data[2] & 0xFF));
        values.put("fstVersion", (data[5] & 0xFF) + "." + (data[6] & 0xFF));
        return values;
    }

    private static Map<String, Object> parseMsg79(byte[] data) {
        if (data.length < 4) {
            return Map.of();
        }
        return Map.of("preheatingSetpoint", (int) data[3]);
    }

    private static Map<String, Object> parseMsg81(byte[] data) {
        if (data.length < 4) {
            return Map.of();
        }
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("supplyTempMin", data[0] & 0xFF);
        values.put("supplyTempMax", data[1] & 0xFF);
        values.put("roomTempMin", data[2] & 0xFF);
        values.put("roomTempMax", data[3] & 0xFF);
        return values;
    }

    private static Map<String, Object> parseMsg87(byte[] data) {
        if (data.length < 2) {
            return Map.of();
        }
        return Map.of("serviceReminderEnabled", (data[1] & 0xFF) == 0x02);
    }

    private static Map<String, Object> parseMsg97(byte[] data) {
        if (data.length < 8) {
            return Map.of();
        }
        int len = 0;
        while (len < 8 && data[len] != 0) {
            len++;
        }
        String model = new String(data, 0, len, StandardCharsets.US_ASCII).trim();
        return Map.of("unitModel", model);
    }

    private static Map<String, Object> parseMsgA3(byte[] data) {
        if (data.length < 3) {
            return Map.of();
        }
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("awayFanSpeed", data[0] & 0xFF);
        values.put("homeFanSpeed", data[1] & 0xFF);
        values.put("boostFanSpeed", data[2] & 0xFF);
        return values;
    }

    private static short readInt16BE(byte[] data, int offset) {
        return (short) (((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF));
    }

    private static int readUInt16BE(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }

    private static String formatUnsignedCsv(byte[] data, int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(data[i] & 0xFF);
        }
        return sb.toString();
    }
}
