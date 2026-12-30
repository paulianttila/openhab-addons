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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.verisure.internal.VerisureMfaState;
import org.openhab.binding.verisure.internal.handler.VerisureBridgeHandler;
import org.openhab.core.thing.ThingStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Interactive Jakarta {@link HttpServlet} served at {@code /verisure} for completing Verisure MFA
 * verification, requesting new codes, and resetting stored trust tokens.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class VerisureAuthServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;
    private static final String CONTENT_TYPE = "text/html;charset=UTF-8";

    private static final String ACTION_REQUEST_MFA = "request-mfa";
    private static final String ACTION_VALIDATE_MFA = "validate-mfa";
    private static final String ACTION_RESET = "reset";
    private static final String ACTION_RESET_AUTH = "reset-auth";

    private final Logger logger = LoggerFactory.getLogger(VerisureAuthServlet.class);
    private final VerisureAuthService authService;
    private final String pageTemplate;
    private final String csrfToken;

    public VerisureAuthServlet(VerisureAuthService authService, String pageTemplate) {
        this.authService = authService;
        this.pageTemplate = pageTemplate;
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        this.csrfToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    String getCsrfToken() {
        return csrfToken;
    }

    @Override
    protected void doGet(@Nullable HttpServletRequest req, @Nullable HttpServletResponse resp)
            throws ServletException, IOException {
        if (resp == null) {
            return;
        }
        renderPage(resp, null, null);
    }

    @Override
    protected void doPost(@Nullable HttpServletRequest req, @Nullable HttpServletResponse resp)
            throws ServletException, IOException {
        if (req == null || resp == null) {
            return;
        }
        String submittedToken = req.getParameter("csrfToken");
        if (submittedToken == null || !MessageDigest.isEqual(csrfToken.getBytes(StandardCharsets.UTF_8),
                submittedToken.getBytes(StandardCharsets.UTF_8))) {
            logger.debug("Rejected /verisure POST due to missing or invalid CSRF token");
            resp.setStatus(HttpServletResponse.SC_FORBIDDEN);
            renderPage(resp, null, "Invalid or missing CSRF token. Please reload the page and try again.");
            return;
        }

        String bridgeUid = req.getParameter("bridgeUid");
        String action = req.getParameter("action");
        if (bridgeUid == null || bridgeUid.isBlank() || action == null || action.isBlank()) {
            logger.debug("Rejected /verisure POST due to missing bridgeUid or action");
            resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            renderPage(resp, null, "Missing bridge UID or action.");
            return;
        }

        VerisureBridgeHandler bridge = authService.getBridge(bridgeUid.trim());
        if (bridge == null) {
            logger.debug("Rejected /verisure POST: bridge not found ({})", bridgeUid);
            resp.setStatus(HttpServletResponse.SC_NOT_FOUND);
            renderPage(resp, null, "Verisure bridge not found: " + bridgeUid);
            return;
        }

        logger.debug("Handling /verisure POST action='{}' for bridge {}", action, bridgeUid);
        switch (action) {
            case ACTION_REQUEST_MFA -> {
                if (bridge.requestMfa()) {
                    renderPage(resp, "Verification code requested for bridge " + bridgeUid + ".", null);
                } else {
                    renderPage(resp, null, "Failed to request verification code for bridge " + bridgeUid + ".");
                }
            }
            case ACTION_VALIDATE_MFA -> {
                String code = req.getParameter("code");
                if (code == null || code.isBlank()) {
                    resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                    renderPage(resp, null, "Please enter the verification code.");
                    return;
                }
                if (bridge.submitMfaCode(code.trim())) {
                    renderPage(resp, "MFA verification succeeded for bridge " + bridgeUid + ".", null);
                } else {
                    renderPage(resp, null, "MFA verification failed for bridge " + bridgeUid + ".");
                }
            }
            case ACTION_RESET, ACTION_RESET_AUTH -> {
                bridge.resetAuthentication();
                renderPage(resp, "Stored trust token and session cookies cleared for bridge " + bridgeUid + ".", null);
            }
            default -> {
                resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                renderPage(resp, null, "Unknown action: " + action);
            }
        }
    }

    private void renderPage(HttpServletResponse resp, @Nullable String infoMessage, @Nullable String errorMessage)
            throws IOException {
        resp.setContentType(CONTENT_TYPE);
        resp.setHeader("Cache-Control", "no-store");
        resp.setHeader("X-Frame-Options", "DENY");
        resp.setHeader("Content-Security-Policy", "frame-ancestors 'none'");

        StringBuilder messagesHtml = new StringBuilder();
        if (infoMessage != null && !infoMessage.isBlank()) {
            messagesHtml.append("<div class='banner info'>").append(escapeHtml(infoMessage)).append("</div>");
        }
        if (errorMessage != null && !errorMessage.isBlank()) {
            messagesHtml.append("<div class='banner error'>").append(escapeHtml(errorMessage)).append("</div>");
        }

        String bridgesHtml = renderBridges(authService.getBridges());
        String html = pageTemplate.replace("${messages}", messagesHtml.toString()).replace("${bridges}", bridgesHtml);
        resp.getWriter().write(html);
        resp.getWriter().flush();
    }

    private String renderBridges(List<VerisureBridgeHandler> bridges) {
        if (bridges.isEmpty()) {
            return "<div class='card'><p>No Verisure Bridge Things are currently configured. Add a Verisure Bridge in openHAB first.</p></div>";
        }
        StringBuilder sb = new StringBuilder();
        for (VerisureBridgeHandler bridge : bridges) {
            String uid = bridge.getThing().getUID().getAsString();
            String label = bridge.getThing().getLabel();
            if (label == null || label.isBlank()) {
                label = uid;
            }
            String account = bridge.getConfiguredUsername();
            VerisureMfaState.Status mfaStatus = bridge.getMfaStatus();
            String badgeLabel;
            String stateClass;
            if (mfaStatus == VerisureMfaState.Status.CODE_REQUESTED) {
                badgeLabel = "MFA_PENDING";
                stateClass = "warn";
            } else if (mfaStatus == VerisureMfaState.Status.CODE_REJECTED
                    || mfaStatus == VerisureMfaState.Status.REQUEST_FAILED) {
                badgeLabel = mfaStatus.name();
                stateClass = "err";
            } else if (bridge.getThing().getStatus() == ThingStatus.ONLINE) {
                badgeLabel = "ONLINE";
                stateClass = "ok";
            } else {
                badgeLabel = bridge.getThing().getStatus().name();
                stateClass = "neutral";
            }

            String statusMessage = bridge.getAuthStatusMessage();
            String escapedUid = escapeHtml(uid);
            String escapedToken = escapeHtml(csrfToken);

            sb.append("<div class='card'>");
            sb.append("<div class='card-header'>");
            sb.append("<div><h2>").append(escapeHtml(label)).append("</h2>");
            sb.append("<div class='meta'>UID: <code>").append(escapedUid).append("</code>");
            if (!account.isBlank()) {
                sb.append(" &middot; Account: <code>").append(escapeHtml(account)).append("</code>");
            }
            sb.append(" &middot; Device trust: <strong>")
                    .append(bridge.hasPersistedTrustToken() ? "Trusted (persisted)" : "Not trusted")
                    .append("</strong>");
            sb.append("</div></div>");
            sb.append("<span class='badge ").append(stateClass).append("'>").append(escapeHtml(badgeLabel))
                    .append("</span>");
            sb.append("</div>");

            sb.append("<p class='status-msg'>").append(escapeHtml(statusMessage)).append("</p>");

            sb.append("<div class='actions'>");
            // Request MFA form
            sb.append("<form method='post' class='inline-form'>");
            sb.append("<input type='hidden' name='csrfToken' value='").append(escapedToken).append("'/>");
            sb.append("<input type='hidden' name='bridgeUid' value='").append(escapedUid).append("'/>");
            sb.append("<input type='hidden' name='action' value='request-mfa'/>");
            sb.append("<button type='submit'>Request New Code</button>");
            sb.append("</form>");

            // Validate MFA form
            sb.append("<form method='post' class='inline-form'>");
            sb.append("<input type='hidden' name='csrfToken' value='").append(escapedToken).append("'/>");
            sb.append("<input type='hidden' name='bridgeUid' value='").append(escapedUid).append("'/>");
            sb.append("<input type='hidden' name='action' value='validate-mfa'/>");
            sb.append(
                    "<label>Code: <input type='text' name='code' autocomplete='one-time-code' inputmode='numeric' placeholder='Verification code' required/></label>");
            sb.append("<button type='submit' class='primary'>Verify Code</button>");
            sb.append("</form>");

            // Reset Trust form
            sb.append("<form method='post' class='inline-form'>");
            sb.append("<input type='hidden' name='csrfToken' value='").append(escapedToken).append("'/>");
            sb.append("<input type='hidden' name='bridgeUid' value='").append(escapedUid).append("'/>");
            sb.append("<input type='hidden' name='action' value='reset'/>");
            sb.append("<button type='submit' class='secondary'>Reset Trust</button>");
            sb.append("</form>");
            sb.append("</div>");

            sb.append("</div>");
        }
        return sb.toString();
    }

    static String escapeHtml(String input) {
        StringBuilder out = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#x27;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
