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
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Length-aware streaming frame extractor for Swegon Casa RS-485 frames.
 * <p>
 * Handles both multi-frame UDP datagrams and arbitrarily fragmented serial byte streams,
 * resynchronizing on bad CRC or embedded {@code 0xCC 0x64} sequences.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class FrameExtractor {

    private static final int MAX_BUFFER_SIZE = 4096;
    private static final int HEADER_SIZE = 6; // CC 64 CTRL DST SRC LEN
    private static final int CRC_SIZE = 2;
    private static final int MIN_DATA_LEN = 3; // TYPE + BANK + FLAG
    private static final int MAX_DATA_LEN = 250;

    private final Logger logger = LoggerFactory.getLogger(FrameExtractor.class);

    private byte[] buffer = new byte[1024];
    private int count = 0;

    /**
     * Feeds raw bytes into the extractor and invokes {@code consumer} for every CRC-verified frame.
     */
    public void feed(byte[] data, int length, Consumer<SwegonFrame> consumer) {
        if (length <= 0) {
            return;
        }
        append(data, length);
        extractFrames(consumer);
    }

    public void reset() {
        count = 0;
    }

    private void append(byte[] data, int length) {
        if (count + length > MAX_BUFFER_SIZE) {
            logger.debug("Frame extractor buffer overflow ({} + {} bytes); resetting buffer", count, length);
            count = 0;
            if (length > MAX_BUFFER_SIZE) {
                return;
            }
        }
        if (count + length > buffer.length) {
            int newCapacity = Math.min(MAX_BUFFER_SIZE, Math.max(buffer.length * 2, count + length));
            buffer = Arrays.copyOf(buffer, newCapacity);
        }
        System.arraycopy(data, 0, buffer, count, length);
        count += length;
    }

    private void extractFrames(Consumer<SwegonFrame> consumer) {
        int pos = 0;
        while (pos < count) {
            // Find sync preamble 0xCC 0x64
            int syncPos = findSync(pos);
            if (syncPos < 0) {
                // Keep trailing 0xCC in case 0x64 arrives in next chunk
                if (count > pos && (buffer[count - 1] & 0xFF) == SYNC_BYTE_1) {
                    pos = count - 1;
                } else {
                    pos = count;
                }
                break;
            }
            pos = syncPos;

            // Need at least header to read LEN
            if (count - pos < HEADER_SIZE) {
                break;
            }

            int dataLen = buffer[pos + 5] & 0xFF;
            if (dataLen < MIN_DATA_LEN || dataLen > MAX_DATA_LEN) {
                logger.debug("Invalid frame dataLen={}; resynchronizing", dataLen);
                pos += 1;
                continue;
            }

            int totalFrameLen = HEADER_SIZE + dataLen + CRC_SIZE;
            if (count - pos < totalFrameLen) {
                // Wait for more bytes
                break;
            }

            // CRC covers bytes [pos+1 .. pos+HEADER_SIZE+dataLen-1] (starts at 0x64, excludes leading 0xCC and CRC)
            int crcLength = (HEADER_SIZE - 1) + dataLen;
            int calcCrc = Crc16CcittFalse.calculate(buffer, pos + 1, crcLength);
            int msgCrc = ((buffer[pos + totalFrameLen - 2] & 0xFF) << 8) | (buffer[pos + totalFrameLen - 1] & 0xFF);

            if (calcCrc != msgCrc) {
                logger.debug("CRC failure: expected=0x{}, calculated=0x{}; resynchronizing",
                        String.format("%04X", msgCrc), String.format("%04X", calcCrc));
                pos += 1;
                continue;
            }

            int ctrl = buffer[pos + 2] & 0xFF;
            int dst = buffer[pos + 3] & 0xFF;
            int src = buffer[pos + 4] & 0xFF;
            int msgType = buffer[pos + 6] & 0xFF;
            int bank = buffer[pos + 7] & 0xFF;
            int flag = buffer[pos + 8] & 0xFF;
            int payloadLen = dataLen - 3;
            byte[] payload = Arrays.copyOfRange(buffer, pos + 9, pos + 9 + payloadLen);

            SwegonFrame frame = new SwegonFrame(ctrl, dst, src, dataLen, msgType, bank, flag, payload);
            pos += totalFrameLen;
            consumer.accept(frame);
        }

        if (pos > 0) {
            int remaining = count - pos;
            if (remaining > 0) {
                System.arraycopy(buffer, pos, buffer, 0, remaining);
            }
            count = remaining;
        }
    }

    private int findSync(int start) {
        for (int i = start; i <= count - 2; i++) {
            if ((buffer[i] & 0xFF) == SYNC_BYTE_1 && (buffer[i + 1] & 0xFF) == SYNC_BYTE_2) {
                return i;
            }
        }
        return -1;
    }
}
