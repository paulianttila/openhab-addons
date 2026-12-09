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
 * Queued RS-485 write command waiting for a {@code 0xA0} token grant and subsequent ACK.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public final class PendingCommand {

    @FunctionalInterface
    public interface PduSupplier {
        byte[] build(int busAddress);
    }

    public static final int DEFAULT_RETRIES = 3;

    private final String name;
    private final PduSupplier pduBuilder;
    private final int expectedMsgType;
    private final int expectedFlagMask;
    private int retries;

    public PendingCommand(String name, PduSupplier pduBuilder, int expectedMsgType, int expectedFlagMask) {
        this(name, pduBuilder, expectedMsgType, expectedFlagMask, DEFAULT_RETRIES);
    }

    public PendingCommand(String name, PduSupplier pduBuilder, int expectedMsgType, int expectedFlagMask, int retries) {
        this.name = name;
        this.pduBuilder = pduBuilder;
        this.expectedMsgType = expectedMsgType;
        this.expectedFlagMask = expectedFlagMask;
        this.retries = retries;
    }

    public String getName() {
        return name;
    }

    public byte[] buildPdu(int busAddress) {
        return pduBuilder.build(busAddress);
    }

    public int getExpectedMsgType() {
        return expectedMsgType;
    }

    public int getExpectedFlagMask() {
        return expectedFlagMask;
    }

    public int getRetries() {
        return retries;
    }

    public void decrementRetries() {
        retries--;
    }
}
