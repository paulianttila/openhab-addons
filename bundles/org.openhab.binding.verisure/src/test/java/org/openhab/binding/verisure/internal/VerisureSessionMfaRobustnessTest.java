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

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.HttpResponseException;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.Response;
import org.eclipse.jetty.http.HttpCookie;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.verisure.internal.VerisureMfaState.Status;
import org.openhab.binding.verisure.internal.VerisureSession.SwitchableCookieStore;
import org.openhab.core.storage.Storage;

import com.google.gson.JsonObject;

/**
 * Regression tests for Verisure MFA and session robustness fixes (#22791).
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class VerisureSessionMfaRobustnessTest {

    private static final String USER = "user@example.com";
    private static final String PASSWORD = "secret";
    private static final String AUTH_STRING = "j_username=" + USER;
    private static final String BRIDGE = "verisure:bridge:test";
    private static final BigDecimal GIID = new BigDecimal("123456");
    private static final String INSTALLATIONS_OK = "[{\"data\":{\"account\":{\"owainstallations\":[]}}}]";

    private HttpClient httpClient = new HttpClient();
    private SwitchableCookieStore cookieStore = new SwitchableCookieStore();
    private MapStorage storage = new MapStorage();
    private VerisureMfaState mfaState = new VerisureMfaState();
    private List<String> recordedUrls = new ArrayList<>();

    @BeforeEach
    public void setUp() {
        httpClient = new HttpClient();
        cookieStore = new SwitchableCookieStore();
        httpClient.setHttpCookieStore(cookieStore);
        storage = new MapStorage();
        mfaState = new VerisureMfaState();
        recordedUrls = new ArrayList<>();
    }

    @AfterEach
    public void tearDown() throws Exception {
        if (httpClient.isStarted()) {
            httpClient.stop();
        }
    }

    @Test
    public void sendCommandAndPostGraphQLRejectWhileMfaPendingWithoutCallingAuthLogin() {
        TestSession session = createSession(request -> {
            String url = request.getURI().toString();
            if (url.endsWith("/login.html")) {
                return okResponse("<html></html>");
            }
            if (url.endsWith("/auth/login")) {
                return okResponse("{\"stepUpToken\":\"stepup-123\"}");
            }
            if (url.endsWith("/auth/mfa")) {
                return okResponse("{\"type\":\"phone\",\"scrambledPhone\":\"+46*******12\"}");
            }
            if (url.endsWith("/graphql")) {
                return response(HttpStatus.UNAUTHORIZED_401, "");
            }
            return okResponse("");
        });

        assertFalse(session.initialize(AUTH_STRING, "1234", USER, PASSWORD, null));
        assertTrue(mfaState.isCodeRequested(USER));
        recordedUrls.clear();

        int cmdStatus = session.sendCommand(VerisureBindingConstants.START_GRAPHQL, "[{}]", GIID);
        JsonObject gqlResult = session.postGraphQL("[{}]", GIID);

        assertEquals(HttpStatus.UNAUTHORIZED_401, cmdStatus);
        assertNull(gqlResult);
        assertTrue(recordedUrls.isEmpty(), "Expected no HTTP requests while MFA is pending, got: " + recordedUrls);
    }

    @Test
    public void sendCommandAndPostGraphQLReuseActiveSessionWithoutCallingAuthLogin() {
        TestSession session = createSession(request -> {
            String url = request.getURI().toString();
            if (url.endsWith("/graphql")) {
                return okResponse(INSTALLATIONS_OK);
            }
            if (url.contains("/setinstallation") || url.endsWith("/login.html")) {
                return okResponse("<html><input name='_csrf' value='csrf1'/></html>");
            }
            return okResponse("{}");
        });

        assertTrue(session.initialize(AUTH_STRING, "1234", USER, PASSWORD, null));
        recordedUrls.clear();

        int cmdStatus = session.sendCommand(VerisureBindingConstants.START_GRAPHQL, "[{}]", GIID);
        JsonObject gqlResult = session.postGraphQL("[{}]", GIID);

        assertEquals(HttpStatus.OK_200, cmdStatus);
        assertNotNull(gqlResult);
        assertFalse(recordedUrls.stream().anyMatch(u -> u.contains("/auth/login")),
                "Active session should not call /auth/login, got: " + recordedUrls);
    }

    @Test
    public void authMfaTimeoutEntersPendingStateAndDoesNotSpamSms() {
        int[] mfaCalls = { 0 };
        TestSession session = createSession(request -> {
            String url = request.getURI().toString();
            if (url.endsWith("/graphql")) {
                return response(HttpStatus.UNAUTHORIZED_401, "");
            }
            if (url.endsWith("/login.html")) {
                return okResponse("<html></html>");
            }
            if (url.endsWith("/auth/login")) {
                return okResponse("{\"stepUpToken\":\"stepup-123\"}");
            }
            if (url.endsWith("/auth/mfa")) {
                mfaCalls[0]++;
                throw new TimeoutException("Read timed out");
            }
            return okResponse("");
        });

        assertFalse(session.initialize(AUTH_STRING, "1234", USER, PASSWORD, null));
        assertEquals(1, mfaCalls[0], "POST /auth/mfa must not retry on timeout");
        assertEquals(Status.CODE_REQUESTED, mfaState.getStatus());
        assertTrue(mfaState.isCodeRequested(USER));

        // Subsequent refresh must not call /auth/login or /auth/mfa again
        recordedUrls.clear();
        assertFalse(session.refresh());
        assertEquals(1, mfaCalls[0]);
        assertTrue(recordedUrls.isEmpty(), "Expected no requests while waiting for MFA code, got: " + recordedUrls);
    }

    @Test
    public void pendingMfaSkipsSessionCheckAndPreservesStepUpCookie() throws Exception {
        URI apiUri = URI.create("https://mypages-api01.verisure.com");
        TestSession session = createSession(request -> {
            String url = request.getURI().toString();
            if (url.endsWith("/graphql")) {
                return response(HttpStatus.UNAUTHORIZED_401, "");
            }
            if (url.endsWith("/login.html")) {
                return okResponse("<html></html>");
            }
            if (url.endsWith("/auth/login")) {
                cookieStore.add(apiUri, HttpCookie.from("vs-stepup", "stepup-cookie-value"));
                return okResponse("{\"stepUpToken\":\"stepup-123\"}");
            }
            if (url.endsWith("/auth/mfa")) {
                return okResponse("{\"type\":\"phone\",\"scrambledPhone\":\"+46*******12\"}");
            }
            return okResponse("");
        });

        assertFalse(session.initialize(AUTH_STRING, "1234", USER, PASSWORD, null));
        assertTrue(mfaState.isCodeRequested(USER));
        assertTrue(cookieStore.all().stream().anyMatch(c -> "vs-stepup".equals(c.getName())));

        // Refresh without a new code must NOT call /graphql or /auth/token and must preserve vs-stepup
        recordedUrls.clear();
        assertFalse(session.refresh());
        assertTrue(recordedUrls.isEmpty(), "Expected no session check or token refresh during pending MFA");
        assertTrue(cookieStore.all().stream().anyMatch(c -> "vs-stepup".equals(c.getName())),
                "vs-stepup cookie must be preserved while MFA is pending");
    }

    @Test
    public void checkSessionStatusTreatsGraphQLErrorOnHttp200AsInvalidSession() {
        int[] graphqlCalls = { 0 };
        TestSession session = createSession(request -> {
            String url = request.getURI().toString();
            if (url.endsWith("/graphql")) {
                graphqlCalls[0]++;
                if (graphqlCalls[0] == 1) {
                    return okResponse("[{\"errors\":[{\"message\":\"Request Failed. Invalid session cookie\"}]}]");
                }
                return okResponse(INSTALLATIONS_OK);
            }
            if (url.endsWith("/login.html")) {
                return okResponse("<html><input name='_csrf' value='csrf1'/></html>");
            }
            if (url.endsWith("/auth/login")) {
                cookieStore.add(URI.create("https://mypages-api01.verisure.com"),
                        HttpCookie.from("vs-access", "fresh-access-token"));
                return okResponse("{}");
            }
            if (url.contains("/j_spring_security_check")) {
                return response(HttpStatus.NOT_FOUND_404, "");
            }
            return okResponse("");
        });

        assertTrue(session.initialize(AUTH_STRING, "1234", USER, PASSWORD, null));
        assertTrue(recordedUrls.stream().anyMatch(u -> u.endsWith("/auth/login")),
                "GraphQL error on HTTP 200 must trigger login instead of treating session as valid");
    }

    @Test
    public void transientCommunicationErrorDoesNotTriggerFullLoginOrWipeCookies() {
        URI mypagesUri = URI.create(VerisureBindingConstants.BASE_URL);
        TestSession session = createSession(request -> {
            String url = request.getURI().toString();
            if (url.endsWith("/graphql")) {
                throw new TimeoutException("Network timeout");
            }
            return okResponse("");
        });

        // Pre-populate a cookie for the same user
        cookieStore.add(mypagesUri, HttpCookie.from("vs-access", "existing-token"));
        assertFalse(session.initialize(AUTH_STRING, "1234", USER, PASSWORD, null));
        assertFalse(recordedUrls.stream().anyMatch(u -> u.endsWith("/auth/login")),
                "Transient timeout must not trigger /auth/login");
        assertFalse(recordedUrls.stream().anyMatch(u -> u.endsWith("/login.html")),
                "Transient timeout must not trigger /login.html");
    }

    @Test
    public void mfaEndpointsFailOverBetweenApiServers() {
        int[] mfaAttempts = { 0 };
        int[] validateAttempts = { 0 };
        int[] trustAttempts = { 0 };

        TestSession session1 = createSession(request -> {
            String url = request.getURI().toString();
            if (url.endsWith("/graphql")) {
                return response(HttpStatus.UNAUTHORIZED_401, "");
            }
            if (url.endsWith("/login.html")) {
                return okResponse("<html></html>");
            }
            if (url.endsWith("/auth/login")) {
                return okResponse("{\"stepUpToken\":\"stepup-123\"}");
            }
            if (url.endsWith("/auth/mfa")) {
                mfaAttempts[0]++;
                if (mfaAttempts[0] == 1) {
                    return response(HttpStatus.SERVICE_UNAVAILABLE_503, "Service Unavailable");
                }
                return okResponse("{\"type\":\"phone\",\"scrambledPhone\":\"+46*******99\"}");
            }
            return okResponse("");
        });

        assertFalse(session1.initialize(AUTH_STRING, "1234", USER, PASSWORD, null));
        assertEquals(2, mfaAttempts[0], "/auth/mfa should fail over to second API server on 503");
        assertEquals(Status.CODE_REQUESTED, mfaState.getStatus());
        assertEquals("+46*******99", mfaState.getDestination());

        // Now submit the MFA code in a new session; first API server returns 503 for both /auth/mfa/validate and
        // /auth/trust
        TestSession session2 = createSession(request -> {
            String url = request.getURI().toString();
            if (url.endsWith("/auth/mfa/validate")) {
                validateAttempts[0]++;
                if (validateAttempts[0] == 1) {
                    return response(HttpStatus.SERVICE_UNAVAILABLE_503, "Service Unavailable");
                }
                return okResponse("{\"accessToken\":\"new-access\",\"refreshToken\":\"new-refresh\"}");
            }
            if (url.endsWith("/auth/trust")) {
                trustAttempts[0]++;
                if (trustAttempts[0] == 1) {
                    return response(HttpStatus.SERVICE_UNAVAILABLE_503, "Service Unavailable");
                }
                return okResponse("{\"trustTokenName\":\"vs-trust-1\",\"trustTokenValue\":\"trust-secret\"}");
            }
            if (url.contains("/j_spring_security_check")) {
                return response(HttpStatus.NOT_FOUND_404, "");
            }
            if (url.endsWith("/graphql")) {
                return okResponse(INSTALLATIONS_OK);
            }
            if (url.endsWith("/login.html")) {
                return okResponse("<html><input name='_csrf' value='csrf1'/></html>");
            }
            return okResponse("");
        });

        assertTrue(session2.initialize(AUTH_STRING, "1234", USER, PASSWORD, "654321"));
        assertEquals(2, validateAttempts[0], "/auth/mfa/validate should fail over to second API server on 503");
        assertEquals(2, trustAttempts[0], "/auth/trust should fail over to second API server on 503");
        assertEquals(Status.NOT_REQUIRED, mfaState.getStatus());
        assertNotNull(storage.get(BRIDGE), "Trust token should be persisted after /auth/trust failover");
    }

    @Test
    public void validateMfa401HttpResponseExceptionMarksCodeRejectedWithoutFailover() {
        int[] validateAttempts = { 0 };
        mfaState.codeRequested(USER, null, "+46*******12");

        TestSession session = createSession(request -> {
            String url = request.getURI().toString();
            if (url.endsWith("/auth/mfa/validate")) {
                validateAttempts[0]++;
                Response jettyResp = mock(Response.class);
                when(jettyResp.getStatus()).thenReturn(HttpStatus.UNAUTHORIZED_401);
                throw new ExecutionException(new HttpResponseException("Unauthorized", jettyResp));
            }
            return okResponse("");
        });

        assertFalse(session.initialize(AUTH_STRING, "1234", USER, PASSWORD, "000000"));
        assertEquals(1, validateAttempts[0], "401 on /auth/mfa/validate must not fail over");
        assertEquals(Status.CODE_REJECTED, mfaState.getStatus());
    }

    @Test
    public void networkExceptionFailsOverOnConnectionError() {
        int[] mfaAttempts = { 0 };
        TestSession session = createSession(request -> {
            String url = request.getURI().toString();
            if (url.endsWith("/graphql")) {
                return response(HttpStatus.UNAUTHORIZED_401, "");
            }
            if (url.endsWith("/login.html")) {
                return okResponse("<html></html>");
            }
            if (url.endsWith("/auth/login")) {
                return okResponse("{\"stepUpToken\":\"stepup-123\"}");
            }
            if (url.endsWith("/auth/mfa")) {
                mfaAttempts[0]++;
                if (mfaAttempts[0] == 1) {
                    throw new ExecutionException(new IOException("Connection refused"));
                }
                return okResponse("{\"type\":\"email\",\"scrambledEmail\":\"u***@example.com\"}");
            }
            return okResponse("");
        });

        assertFalse(session.initialize(AUTH_STRING, "1234", USER, PASSWORD, null));
        assertEquals(2, mfaAttempts[0], "/auth/mfa should fail over on connection error");
        assertEquals("u***@example.com", mfaState.getDestination());
    }

    @FunctionalInterface
    private interface RequestHandler {
        ContentResponse handle(Request request) throws ExecutionException, InterruptedException, TimeoutException;
    }

    private TestSession createSession(RequestHandler handler) {
        return new TestSession(httpClient, mfaState, storage, BRIDGE, handler);
    }

    private ContentResponse okResponse(String body) {
        return response(HttpStatus.OK_200, body);
    }

    private ContentResponse response(int status, String body) {
        ContentResponse resp = mock(ContentResponse.class);
        when(resp.getStatus()).thenReturn(status);
        when(resp.getContentAsString()).thenReturn(body);
        return resp;
    }

    private class TestSession extends VerisureSession {
        private final RequestHandler handler;

        TestSession(HttpClient httpClient, VerisureMfaState mfaState, Storage<String> storage, String trustTokenKey,
                RequestHandler handler) {
            super(httpClient, mfaState, storage, trustTokenKey);
            this.handler = handler;
        }

        @Override
        ContentResponse send(Request request) throws ExecutionException, InterruptedException, TimeoutException {
            recordedUrls.add(request.getURI().toString());
            return handler.handle(request);
        }
    }

    private static class MapStorage implements Storage<String> {
        private final Map<String, @Nullable String> values = new HashMap<>();

        @Override
        public @Nullable String put(String key, @Nullable String value) {
            return values.put(key, value);
        }

        @Override
        public @Nullable String remove(String key) {
            return values.remove(key);
        }

        @Override
        public boolean containsKey(String key) {
            return values.containsKey(key);
        }

        @Override
        public @Nullable String get(String key) {
            return values.get(key);
        }

        @Override
        public Collection<String> getKeys() {
            return values.keySet();
        }

        @Override
        public Collection<@Nullable String> getValues() {
            return values.values();
        }
    }
}
