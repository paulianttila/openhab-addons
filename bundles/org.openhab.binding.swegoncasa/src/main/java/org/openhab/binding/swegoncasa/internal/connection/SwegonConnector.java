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
package org.openhab.binding.swegoncasa.internal.connection;

import java.io.IOException;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Abstraction over Swegon Casa RS-485 transports (UDP gateway or direct serial port).
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public interface SwegonConnector {

    void connect(SwegonFrameListener listener) throws IOException;

    void disconnect();

    boolean send(byte[] frame);

    boolean isConnected();
}
