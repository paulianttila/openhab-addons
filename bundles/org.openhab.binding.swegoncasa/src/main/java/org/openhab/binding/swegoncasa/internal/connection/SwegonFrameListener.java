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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.swegoncasa.internal.protocol.SwegonFrame;

/**
 * Listener receiving extracted Swegon RS-485 frames and transport errors from a {@link SwegonConnector}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public interface SwegonFrameListener {

    void onFrameReceived(SwegonFrame frame);

    void onConnectionError(String reason);
}
