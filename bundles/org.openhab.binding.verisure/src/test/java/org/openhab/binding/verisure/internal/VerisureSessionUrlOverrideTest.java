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
package org.openhab.binding.verisure.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.storage.Storage;

/**
 * Unit tests for loopback-only URL overrides in {@link VerisureSession}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class VerisureSessionUrlOverrideTest {

    @AfterEach
    public void clearSystemProperties() {
        System.clearProperty(VerisureSession.PROP_SERVER01_URL);
        System.clearProperty(VerisureSession.PROP_SERVER02_URL);
        System.clearProperty(VerisureSession.PROP_MYPAGES_URL);
    }

    @Test
    public void acceptsLoopbackUrlOverrides() {
        System.setProperty(VerisureSession.PROP_SERVER01_URL, "http://127.0.0.1:8081/");
        System.setProperty(VerisureSession.PROP_SERVER02_URL, "http://localhost:8082");
        System.setProperty(VerisureSession.PROP_MYPAGES_URL, "http://[::1]:8083/");

        @SuppressWarnings("unchecked")
        VerisureSession session = new VerisureSession(mock(HttpClient.class), new VerisureMfaState(),
                mock(Storage.class), "verisure:bridge:test");

        assertEquals(List.of("http://127.0.0.1:8081", "http://localhost:8082"), session.getApiServers());
        assertEquals("http://127.0.0.1:8081", session.getApiServerInUse());
        assertEquals("http://[::1]:8083", session.getMypagesBaseUrl());
    }

    @Test
    public void rejectsNonLoopbackAndInvalidUrlOverrides() {
        System.setProperty(VerisureSession.PROP_SERVER01_URL, "https://evil.example.com");
        System.setProperty(VerisureSession.PROP_SERVER02_URL, "http://192.168.1.10:8082");
        System.setProperty(VerisureSession.PROP_MYPAGES_URL, "file:///etc/passwd");

        @SuppressWarnings("unchecked")
        VerisureSession session = new VerisureSession(mock(HttpClient.class), new VerisureMfaState(),
                mock(Storage.class), "verisure:bridge:test");

        assertEquals(List.of("https://mypages-api01.verisure.com", "https://mypages-api02.verisure.com"),
                session.getApiServers());
        assertEquals("https://mypages.verisure.com", session.getMypagesBaseUrl());
    }
}
