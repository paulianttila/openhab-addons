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

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Factory methods for building Swegon Casa RS-485 control and bus-management frames.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public final class SwegonFrames {

    private SwegonFrames() {
    }

    public static byte[] buildClaimAddress(int addr) {
        return new PduBuilder(CTRL_RESPONSE, ADDR_UNIT, addr, MSG_BEACON).withBank(BANK_USER).withFlag(FLAG_NONE)
                .withPayload((byte) (addr & 0xFF)).build();
    }

    public static byte[] buildTokenRelease(int addr) {
        return new PduBuilder(CTRL_RESPONSE, ADDR_UNIT, addr, MSG_TOKEN_GRANT).withBank(BANK_USER).withFlag(FLAG_NONE)
                .withPayload((byte) 0x00).build();
    }

    public static byte[] buildPollTemps(int addr) {
        return new PduBuilder(CTRL_REQUEST, ADDR_UNIT, addr, MSG_POLL_TEMPS).withBank(BANK_USER).withFlag(FLAG_POLL)
                .build();
    }

    public static byte[] buildPollStatus(int addr) {
        return new PduBuilder(CTRL_REQUEST, ADDR_UNIT, addr, MSG_POLL_STATUS).withBank(BANK_USER).withFlag(FLAG_POLL)
                .build();
    }

    public static byte[] buildSetFanSpeed(int addr, int speed) {
        if (speed < 1 || speed > 5) {
            throw new IllegalArgumentException("Fan speed must be 1-5, got " + speed);
        }
        return new PduBuilder(CTRL_REQUEST, ADDR_UNIT, addr, MSG_SET_MODE_FAN).withBank(BANK_USER).withPayloadSize(8)
                .setByte(MODE_FAN_OPERATING_MODE, OperatingMode.HOME.getCode()).setByte(MODE_FAN_UNIT_STATE, 0x01)
                .setField(MODE_FAN_DISPLAY_MODE, 0x01).setField(MODE_FAN_SPEED, speed)
                .setField(MODE_FAN_OVERRIDE_CLEAR, 0x00).build();
    }

    public static byte[] buildSetOperatingMode(int addr, OperatingMode mode, int boostMinutes) {
        if (boostMinutes < 0 || boostMinutes > 240) {
            throw new IllegalArgumentException("Boost minutes must be 0-240, got " + boostMinutes);
        }
        return new PduBuilder(CTRL_REQUEST, ADDR_UNIT, addr, MSG_SET_MODE_FAN).withBank(BANK_USER).withPayloadSize(8)
                .setField(MODE_FAN_OPERATING_MODE, mode.getCode()).setField(MODE_FAN_BOOST_TIMER, boostMinutes).build();
    }

    public static byte[] buildSetBoost(int addr, int minutes) {
        if (minutes < 0 || minutes > 240) {
            throw new IllegalArgumentException("Boost minutes must be 0-240, got " + minutes);
        }
        if (minutes == 0) {
            return buildSetOperatingMode(addr, OperatingMode.HOME, 0);
        }
        return buildSetOperatingMode(addr, OperatingMode.BOOST, minutes);
    }

    public static byte[] buildSetClock(int addr, int weekday, int hour, int minute, int second) {
        if (weekday < 0 || weekday > 6) {
            throw new IllegalArgumentException("Weekday must be 0-6 (Mon-Sun), got " + weekday);
        }
        if (hour < 0 || hour > 23) {
            throw new IllegalArgumentException("Hour must be 0-23, got " + hour);
        }
        if (minute < 0 || minute > 59) {
            throw new IllegalArgumentException("Minute must be 0-59, got " + minute);
        }
        if (second < 0 || second > 59) {
            throw new IllegalArgumentException("Second must be 0-59, got " + second);
        }
        return new PduBuilder(CTRL_REQUEST, ADDR_UNIT, addr, MSG_SET_UNIT_CLOCK).withBank(BANK_USER).withPayloadSize(4)
                .setField(CLOCK_WEEKDAY, weekday).setField(CLOCK_HOUR, hour).setField(CLOCK_MINUTE, minute)
                .setField(CLOCK_SECOND, second).build();
    }

    public static byte[] buildSetFireplace(int addr, boolean enabled) {
        return new PduBuilder(CTRL_REQUEST, ADDR_UNIT, addr, MSG_SET_FIREPLACE).withBank(BANK_USER).withPayloadSize(5)
                .setField(FIREPLACE_ACTIVE, enabled ? 0x02 : 0x01).build();
    }
}
