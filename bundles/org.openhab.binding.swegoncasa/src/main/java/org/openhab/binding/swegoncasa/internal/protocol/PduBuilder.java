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

import java.util.Arrays;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Fluent builder for Swegon Casa RS-485 PDUs with automatic {@code FLAG} bitmask and CRC-16/CCITT-FALSE checksum.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public final class PduBuilder {

    private final int ctrl;
    private final int dst;
    private final int src;
    private final int msgType;
    private int bank = BANK_USER;
    private int flag = FLAG_NONE;
    private byte[] payload = new byte[0];

    public PduBuilder(int ctrl, int dst, int src, int msgType) {
        this.ctrl = ctrl & 0xFF;
        this.dst = dst & 0xFF;
        this.src = src & 0xFF;
        this.msgType = msgType & 0xFF;
    }

    public PduBuilder withBank(int bank) {
        this.bank = bank & 0xFF;
        return this;
    }

    public PduBuilder withFlag(int flag) {
        this.flag = flag & 0xFF;
        return this;
    }

    public PduBuilder withPayloadSize(int size) {
        this.payload = new byte[size];
        return this;
    }

    public PduBuilder withPayload(byte... payload) {
        this.payload = Arrays.copyOf(payload, payload.length);
        return this;
    }

    /**
     * Sets a payload byte without modifying the {@code FLAG} bitmask.
     */
    public PduBuilder setByte(int index, int value) {
        this.payload[index] = (byte) (value & 0xFF);
        return this;
    }

    /**
     * Sets a payload byte and sets its corresponding bit ({@code 1 << index}) in {@code FLAG}.
     */
    public PduBuilder setField(int index, int value) {
        this.payload[index] = (byte) (value & 0xFF);
        this.flag |= (1 << index);
        return this;
    }

    public byte[] build() {
        int dataLen = 3 + payload.length; // TYPE + BANK + FLAG + PAYLOAD
        int totalLen = 6 + dataLen + 2; // CC 64 CTRL DST SRC LEN + body + CRC16
        byte[] frame = new byte[totalLen];
        frame[0] = (byte) SYNC_BYTE_1;
        frame[1] = (byte) SYNC_BYTE_2;
        frame[2] = (byte) ctrl;
        frame[3] = (byte) dst;
        frame[4] = (byte) src;
        frame[5] = (byte) dataLen;
        frame[6] = (byte) msgType;
        frame[7] = (byte) bank;
        frame[8] = (byte) flag;
        System.arraycopy(payload, 0, frame, 9, payload.length);

        int crc = Crc16CcittFalse.calculate(frame, 1, totalLen - 3);
        frame[totalLen - 2] = (byte) ((crc >> 8) & 0xFF);
        frame[totalLen - 1] = (byte) (crc & 0xFF);
        return frame;
    }
}
