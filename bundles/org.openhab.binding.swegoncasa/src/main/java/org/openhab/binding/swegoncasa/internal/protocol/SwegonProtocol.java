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

import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Swegon Casa RS-485 bus protocol constants and enumerations.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public final class SwegonProtocol {

    public static final int SYNC_BYTE_1 = 0xCC;
    public static final int SYNC_BYTE_2 = 0x64;

    public static final int CTRL_REQUEST = 0x45;
    public static final int CTRL_RESPONSE = 0x85;

    public static final int ADDR_UNIT = 0x0A;
    public static final int ADDR_BROADCAST = 0xFD;
    public static final int ADDR_SLAVE_MIN = 0x01;
    public static final int ADDR_SLAVE_MAX = 0x09;

    public static final int BANK_USER = 0x00;
    public static final int BANK_CONFIG = 0x01;
    public static final int BANK_FACTORY = 0x02;

    public static final int FLAG_NONE = 0x00;
    public static final int FLAG_OPERATING_MODE = 0x01;
    public static final int FLAG_FAN_SPEED = 0x08;
    public static final int FLAG_CLOCK_ALL = 0x0F;
    public static final int FLAG_FIREPLACE_ACTIVE = 0x10;
    public static final int FLAG_BROADCAST = 0xA0;
    public static final int FLAG_POLL = 0xFF;

    public static final int ACK_OK = 0x01;

    // Message types
    public static final int MSG_POLL_TEMPS = 0x10;
    public static final int MSG_POLL_STATUS = 0x11;
    public static final int MSG_SET_MODE_FAN = 0x20;
    public static final int MSG_MODE_FAN = 0x21;
    public static final int MSG_SUPPLY_FAN_CURVE = 0x23;
    public static final int MSG_EXTRACT_FAN_CURVE = 0x25;
    public static final int MSG_SET_FIREPLACE = 0x30;
    public static final int MSG_FIREPLACE_CONFIG = 0x31;
    public static final int MSG_BOOST_CONFIG = 0x33;
    public static final int MSG_CLOCK_CONFIG = 0x37;
    public static final int MSG_SUMMER_COOLING = 0x3D;
    public static final int MSG_SET_REHEATING = 0x4C;
    public static final int MSG_REHEATING = 0x4D;
    public static final int MSG_SERVICE_CONFIG = 0x51;
    public static final int MSG_SET_UNIT_CLOCK = 0x54;
    public static final int MSG_UNIT_CLOCK = 0x55;
    public static final int MSG_WEEKLY_CLOCK = 0x6F;
    public static final int MSG_LIVE_TELEMETRY = 0x71;
    public static final int MSG_LIVE_STATUS = 0x73;
    public static final int MSG_FIRMWARE_VERSION = 0x75;
    public static final int MSG_PREHEATING = 0x79;
    public static final int MSG_TEMP_LIMITS = 0x81;
    public static final int MSG_SERVICE_REMINDER = 0x87;
    public static final int MSG_UNIT_MODEL = 0x97;
    public static final int MSG_TOKEN_GRANT = 0xA0;
    public static final int MSG_PROFILE_FAN_SPEEDS = 0xA3;
    public static final int MSG_BEACON = 0xAA;

    // Payload field indices for 0x20 / 0x21 (Mode/Fan)
    public static final int MODE_FAN_OPERATING_MODE = 0;
    public static final int MODE_FAN_UNIT_STATE = 1;
    public static final int MODE_FAN_DISPLAY_MODE = 2;
    public static final int MODE_FAN_SPEED = 3;
    public static final int MODE_FAN_OVERRIDE_CLEAR = 5;
    public static final int MODE_FAN_BOOST_TIMER = 7;

    // Payload field indices for 0x54 / 0x55 (Clock)
    public static final int CLOCK_WEEKDAY = 0;
    public static final int CLOCK_HOUR = 1;
    public static final int CLOCK_MINUTE = 2;
    public static final int CLOCK_SECOND = 3;

    // Payload field indices for 0x30 / 0x31 (Fireplace)
    public static final int FIREPLACE_DURATION = 0;
    public static final int FIREPLACE_ACTIVE = 4;

    private SwegonProtocol() {
    }

    /**
     * Ventilation unit operating mode.
     */
    public enum OperatingMode {
        AWAY(0),
        HOME(1),
        BOOST(2);

        private final int code;

        OperatingMode(int code) {
            this.code = code;
        }

        public int getCode() {
            return code;
        }

        public static @Nullable OperatingMode fromCode(int code) {
            for (OperatingMode mode : values()) {
                if (mode.code == code) {
                    return mode;
                }
            }
            return null;
        }

        public static @Nullable OperatingMode parse(String raw) {
            String normalized = raw.trim().toUpperCase(Locale.ROOT);
            return switch (normalized) {
                case "0", "AWAY" -> AWAY;
                case "1", "HOME" -> HOME;
                case "2", "BOOST" -> BOOST;
                default -> null;
            };
        }
    }
}
