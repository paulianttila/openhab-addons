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
 * Immutable representation of a CRC-verified Swegon Casa RS-485 frame.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public final class SwegonFrame {

    private final int ctrl;
    private final int dst;
    private final int src;
    private final int dataLen;
    private final int msgType;
    private final int bank;
    private final int flag;
    private final byte[] payload;

    public SwegonFrame(int ctrl, int dst, int src, int dataLen, int msgType, int bank, int flag, byte[] payload) {
        this.ctrl = ctrl & 0xFF;
        this.dst = dst & 0xFF;
        this.src = src & 0xFF;
        this.dataLen = dataLen & 0xFF;
        this.msgType = msgType & 0xFF;
        this.bank = bank & 0xFF;
        this.flag = flag & 0xFF;
        this.payload = Arrays.copyOf(payload, payload.length);
    }

    public int getCtrl() {
        return ctrl;
    }

    public int getDst() {
        return dst;
    }

    public int getSrc() {
        return src;
    }

    public int getDataLen() {
        return dataLen;
    }

    public int getMsgType() {
        return msgType;
    }

    public int getBank() {
        return bank;
    }

    public int getFlag() {
        return flag;
    }

    public byte[] getPayload() {
        return Arrays.copyOf(payload, payload.length);
    }

    public int getPayloadLength() {
        return payload.length;
    }

    public int getPayloadUnsigned(int index) {
        return payload[index] & 0xFF;
    }

    public byte getPayloadSigned(int index) {
        return payload[index];
    }

    public boolean isBroadcast() {
        return dst == ADDR_BROADCAST && flag == FLAG_BROADCAST;
    }

    public boolean isPollResponse() {
        return ctrl == CTRL_RESPONSE && src == ADDR_UNIT && dst >= ADDR_SLAVE_MIN && dst <= ADDR_SLAVE_MAX
                && (msgType == MSG_POLL_TEMPS || msgType == MSG_POLL_STATUS);
    }

    /**
     * Returns the raw body starting immediately after {@code TYPE} ({@code [bank, flag, ...payload]}).
     * Used by poll responses ({@code 0x10}/{@code 0x11}) which omit the {@code BANK}/{@code FLAG} header.
     */
    public byte[] getRawBody() {
        byte[] body = new byte[2 + payload.length];
        body[0] = (byte) bank;
        body[1] = (byte) flag;
        System.arraycopy(payload, 0, body, 2, payload.length);
        return body;
    }

    public String getFrameKey() {
        if (isPollResponse()) {
            return String.format("%02X:--:%02X:%02X", msgType, src, dst);
        }
        return String.format("%02X:%02X:%02X:%02X", msgType, bank, src, dst);
    }

    @Override
    public String toString() {
        return String.format(
                "SwegonFrame[ctrl=0x%02X, dst=0x%02X, src=0x%02X, len=%d, type=0x%02X, bank=0x%02X, flag=0x%02X]", ctrl,
                dst, src, dataLen, msgType, bank, flag);
    }
}
