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
package org.openhab.binding.swegoncasa.internal.config;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Thing configuration for Swegon Casa UDP and Serial Things.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class SwegonCasaConfiguration {

    // UDP parameters
    public int port = 9999;
    public String sendHost = "";
    public int sendPort = 0;

    // Serial parameters
    public String serialPort = "";

    // Common parameters
    public boolean enableControl = false;
    public boolean enablePolling = false;
    public int pollInterval = 10;
    public int throttleTime = 5;
    public int refreshInterval = 300;
    public int offlineTimeout = 60;
}
