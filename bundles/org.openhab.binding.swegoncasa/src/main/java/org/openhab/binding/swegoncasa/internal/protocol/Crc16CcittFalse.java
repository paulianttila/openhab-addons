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

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * CRC-16/CCITT-FALSE checksum implementation (polynomial 0x1021, initial value 0xFFFF, no reflection, no final XOR).
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public final class Crc16CcittFalse {

    private static final int POLYNOMIAL = 0x1021;
    private static final int INITIAL_VALUE = 0xFFFF;

    private Crc16CcittFalse() {
    }

    /**
     * Computes CRC-16/CCITT-FALSE over the entire array.
     */
    public static int calculate(byte[] data) {
        return calculate(data, 0, data.length);
    }

    /**
     * Computes CRC-16/CCITT-FALSE over {@code length} bytes starting at {@code offset}.
     */
    public static int calculate(byte[] data, int offset, int length) {
        int crc = INITIAL_VALUE;
        for (int i = offset; i < offset + length; i++) {
            crc ^= (data[i] & 0xFF) << 8;
            for (int bit = 0; bit < 8; bit++) {
                if ((crc & 0x8000) != 0) {
                    crc = ((crc << 1) ^ POLYNOMIAL) & 0xFFFF;
                } else {
                    crc = (crc << 1) & 0xFFFF;
                }
            }
        }
        return crc;
    }
}
