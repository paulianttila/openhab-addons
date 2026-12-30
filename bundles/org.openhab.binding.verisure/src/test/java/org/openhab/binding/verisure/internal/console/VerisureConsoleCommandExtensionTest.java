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
package org.openhab.binding.verisure.internal.console;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.verisure.internal.VerisureMfaState;
import org.openhab.binding.verisure.internal.handler.VerisureBridgeHandler;
import org.openhab.binding.verisure.internal.web.VerisureAuthService;
import org.openhab.core.io.console.Console;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;

/**
 * Unit tests for {@link VerisureConsoleCommandExtension}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class VerisureConsoleCommandExtensionTest {

    private static final String BRIDGE_UID = "verisure:bridge:home";

    private VerisureAuthService authService = mock(VerisureAuthService.class);
    private VerisureBridgeHandler bridgeHandler = mock(VerisureBridgeHandler.class);
    private VerisureConsoleCommandExtension extension = new VerisureConsoleCommandExtension(authService);
    private List<String> output = new ArrayList<>();
    private Console console = mock(Console.class);

    @BeforeEach
    public void setUp() {
        authService = mock(VerisureAuthService.class);
        bridgeHandler = mock(VerisureBridgeHandler.class);
        Bridge bridge = mock(Bridge.class);
        when(bridge.getUID()).thenReturn(new ThingUID(BRIDGE_UID));
        when(bridge.getStatus()).thenReturn(ThingStatus.OFFLINE);
        when(bridgeHandler.getThing()).thenReturn(bridge);
        when(bridgeHandler.getMfaStatus()).thenReturn(VerisureMfaState.Status.CODE_REQUESTED);
        when(bridgeHandler.hasPersistedTrustToken()).thenReturn(false);
        when(bridgeHandler.getAuthStatusMessage()).thenReturn("Verification code sent to +46*******12.");

        when(authService.getBridges()).thenReturn(List.of(bridgeHandler));
        when(authService.getBridge(BRIDGE_UID)).thenReturn(bridgeHandler);

        extension = new VerisureConsoleCommandExtension(authService);
        output = new ArrayList<>();
        console = mock(Console.class);
        doAnswer(invocation -> {
            output.add(invocation.getArgument(0, String.class));
            return null;
        }).when(console).println(anyString());
    }

    @Test
    public void statusPrintsRegisteredBridges() {
        extension.execute(new String[] { "status" }, console);

        assertEquals(1, output.size());
        assertTrue(output.get(0).contains(BRIDGE_UID));
        assertTrue(output.get(0).contains("CODE_REQUESTED"));
    }

    @Test
    public void mfaSubmitsCodeToBridge() {
        when(bridgeHandler.submitMfaCode("654321")).thenReturn(true);

        extension.execute(new String[] { "mfa", BRIDGE_UID, "654321" }, console);

        verify(bridgeHandler).submitMfaCode("654321");
        assertTrue(output.stream().anyMatch(line -> line.contains("succeeded")));
    }

    @Test
    public void requestMfaRequestsNewCode() {
        when(bridgeHandler.requestMfa()).thenReturn(true);

        extension.execute(new String[] { "request-mfa", BRIDGE_UID }, console);

        verify(bridgeHandler).requestMfa();
        assertTrue(output.stream().anyMatch(line -> line.contains("requested")));
    }

    @Test
    public void resetClearsAuthentication() {
        extension.execute(new String[] { "reset", BRIDGE_UID }, console);

        verify(bridgeHandler).resetAuthentication();
        assertTrue(output.stream().anyMatch(line -> line.contains("cleared")));
    }

    @Test
    public void unknownBridgeReportsNotFound() {
        extension.execute(new String[] { "mfa", "verisure:bridge:unknown", "123456" }, console);

        assertTrue(output.stream().anyMatch(line -> line.contains("not found")));
    }
}
