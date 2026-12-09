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
 * Callback notified when the ventilation unit ACKs a mode/fan write command with confirmed state values.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
@FunctionalInterface
public interface BusAckListener {

    void onModeFanConfirmed(int operatingMode, int fanSpeed);
}
