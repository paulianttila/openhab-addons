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
package org.openhab.binding.verisure.internal.web;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.verisure.internal.VerisureMfaState;
import org.openhab.binding.verisure.internal.handler.VerisureBridgeHandler;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Unit tests for {@link VerisureAuthServlet}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class VerisureAuthServletTest {

    private static final String TEMPLATE = "<html><body>${messages}${bridges}</body></html>";
    private static final String BRIDGE_UID = "verisure:bridge:home";

    private VerisureAuthService authService = mock(VerisureAuthService.class);
    private VerisureBridgeHandler bridgeHandler = mock(VerisureBridgeHandler.class);
    private VerisureAuthServlet servlet = new VerisureAuthServlet(authService, TEMPLATE);

    @BeforeEach
    public void setUp() {
        authService = mock(VerisureAuthService.class);
        bridgeHandler = mock(VerisureBridgeHandler.class);
        Bridge bridge = mock(Bridge.class);
        when(bridge.getUID()).thenReturn(new ThingUID(BRIDGE_UID));
        when(bridge.getLabel()).thenReturn("My <Verisure> Bridge");
        when(bridge.getStatus()).thenReturn(ThingStatus.OFFLINE);
        when(bridgeHandler.getThing()).thenReturn(bridge);
        when(bridgeHandler.getConfiguredUsername()).thenReturn("user@example.com");
        when(bridgeHandler.getMfaStatus()).thenReturn(VerisureMfaState.Status.CODE_REQUESTED);
        when(bridgeHandler.getAuthStatusMessage())
                .thenReturn("Verification code sent to +46*******12. Enter the code to trust this device.");
        when(bridgeHandler.hasPersistedTrustToken()).thenReturn(false);

        when(authService.getBridges()).thenReturn(List.of(bridgeHandler));
        when(authService.getBridge(BRIDGE_UID)).thenReturn(bridgeHandler);

        servlet = new VerisureAuthServlet(authService, TEMPLATE);
    }

    @Test
    public void doGetRendersBridgeCardAndEscapesHtml() throws Exception {
        HttpServletRequest req = mock(HttpServletRequest.class);
        HttpServletResponse resp = mock(HttpServletResponse.class);
        StringWriter body = new StringWriter();
        when(resp.getWriter()).thenReturn(new PrintWriter(body));

        servlet.doGet(req, resp);

        verify(resp).setHeader("Cache-Control", "no-store");
        verify(resp).setHeader("X-Frame-Options", "DENY");
        String html = body.toString();
        assertTrue(html.contains("My &lt;Verisure&gt; Bridge"));
        assertTrue(html.contains("MFA_PENDING"));
        assertTrue(html.contains("+46*******12"));
        assertTrue(html.contains(servlet.getCsrfToken()));
    }

    @Test
    public void doPostRejectsMissingOrInvalidCsrfToken() throws Exception {
        HttpServletRequest req = mock(HttpServletRequest.class);
        HttpServletResponse resp = mock(HttpServletResponse.class);
        StringWriter body = new StringWriter();
        when(resp.getWriter()).thenReturn(new PrintWriter(body));
        when(req.getParameter("csrfToken")).thenReturn("wrong-token");
        when(req.getParameter("bridgeUid")).thenReturn(BRIDGE_UID);
        when(req.getParameter("action")).thenReturn("validate-mfa");

        servlet.doPost(req, resp);

        verify(resp).setStatus(HttpServletResponse.SC_FORBIDDEN);
        verify(bridgeHandler, never()).submitMfaCode(anyString());
        assertTrue(body.toString().contains("Invalid or missing CSRF token"));
    }

    @Test
    public void doPostValidateMfaCallsBridgeSubmitMfaCode() throws Exception {
        HttpServletRequest req = mock(HttpServletRequest.class);
        HttpServletResponse resp = mock(HttpServletResponse.class);
        StringWriter body = new StringWriter();
        when(resp.getWriter()).thenReturn(new PrintWriter(body));
        when(req.getParameter("csrfToken")).thenReturn(servlet.getCsrfToken());
        when(req.getParameter("bridgeUid")).thenReturn(BRIDGE_UID);
        when(req.getParameter("action")).thenReturn("validate-mfa");
        when(req.getParameter("code")).thenReturn(" 123456 ");
        when(bridgeHandler.submitMfaCode("123456")).thenReturn(true);

        servlet.doPost(req, resp);

        verify(bridgeHandler).submitMfaCode("123456");
        assertTrue(body.toString().contains("MFA verification succeeded"));
    }

    @Test
    public void doPostRequestMfaCallsBridgeRequestMfa() throws Exception {
        HttpServletRequest req = mock(HttpServletRequest.class);
        HttpServletResponse resp = mock(HttpServletResponse.class);
        StringWriter body = new StringWriter();
        when(resp.getWriter()).thenReturn(new PrintWriter(body));
        when(req.getParameter("csrfToken")).thenReturn(servlet.getCsrfToken());
        when(req.getParameter("bridgeUid")).thenReturn(BRIDGE_UID);
        when(req.getParameter("action")).thenReturn("request-mfa");
        when(bridgeHandler.requestMfa()).thenReturn(true);

        servlet.doPost(req, resp);

        verify(bridgeHandler).requestMfa();
        assertTrue(body.toString().contains("Verification code requested"));
    }

    @Test
    public void doPostResetCallsBridgeResetAuthentication() throws Exception {
        HttpServletRequest req = mock(HttpServletRequest.class);
        HttpServletResponse resp = mock(HttpServletResponse.class);
        StringWriter body = new StringWriter();
        when(resp.getWriter()).thenReturn(new PrintWriter(body));
        when(req.getParameter("csrfToken")).thenReturn(servlet.getCsrfToken());
        when(req.getParameter("bridgeUid")).thenReturn(BRIDGE_UID);
        when(req.getParameter("action")).thenReturn("reset");

        servlet.doPost(req, resp);

        verify(bridgeHandler).resetAuthentication();
        assertTrue(body.toString().contains("cleared"));
    }

    @Test
    public void escapeHtmlEscapesSpecialCharacters() {
        assertEquals("&amp;&lt;&gt;&quot;&#x27;", VerisureAuthServlet.escapeHtml("&<>\"'"));
    }
}
