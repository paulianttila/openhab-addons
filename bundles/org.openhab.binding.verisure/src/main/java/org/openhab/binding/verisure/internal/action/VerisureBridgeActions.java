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
package org.openhab.binding.verisure.internal.action;

import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.verisure.internal.handler.VerisureBridgeHandler;
import org.openhab.core.automation.annotation.ActionInput;
import org.openhab.core.automation.annotation.ActionOutput;
import org.openhab.core.automation.annotation.ActionOutputs;
import org.openhab.core.automation.annotation.RuleAction;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.binding.ThingActionsScope;
import org.openhab.core.thing.binding.ThingHandler;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Thing Actions for {@link VerisureBridgeHandler} allowing rules and Main UI to trigger immediate polls,
 * refresh climate sensors, or manage MFA verification.
 *
 * @author Pauli Anttila - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = VerisureBridgeActions.class)
@ThingActionsScope(name = "verisure")
@NonNullByDefault
public class VerisureBridgeActions implements ThingActions {

    private final Logger logger = LoggerFactory.getLogger(VerisureBridgeActions.class);
    private @Nullable VerisureBridgeHandler handler;

    @Override
    public void setThingHandler(@Nullable ThingHandler handler) {
        this.handler = handler instanceof VerisureBridgeHandler bridgeHandler ? bridgeHandler : null;
    }

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return handler;
    }

    @RuleAction(label = "Refresh Verisure Status", description = "Trigger an immediate refresh of all Verisure devices.")
    public @ActionOutputs({ @ActionOutput(name = "success", label = "Success", type = "java.lang.Boolean"),
            @ActionOutput(name = "message", label = "Message", type = "java.lang.String") }) Map<String, Object> refresh() {
        VerisureBridgeHandler bridge = handler;
        if (bridge == null) {
            logger.warn("VerisureBridgeHandler is not set; cannot refresh");
            return Map.of("success", false, "message", "Bridge handler is not available");
        }
        logger.debug("Action 'refresh' invoked on bridge {}", bridge.getUID());
        bridge.triggerRefreshNow();
        return Map.of("success", true, "message", "Refresh scheduled");
    }

    @RuleAction(label = "Refresh Climate Sensors", description = "Ask all Verisure climate sensors to report fresh temperature and humidity values.")
    public @ActionOutputs({ @ActionOutput(name = "success", label = "Success", type = "java.lang.Boolean"),
            @ActionOutput(name = "message", label = "Message", type = "java.lang.String") }) Map<String, Object> refreshClimateSensors() {
        VerisureBridgeHandler bridge = handler;
        if (bridge == null) {
            logger.warn("VerisureBridgeHandler is not set; cannot refresh climate sensors");
            return Map.of("success", false, "message", "Bridge handler is not available");
        }
        logger.debug("Action 'refreshClimateSensors' invoked on bridge {}", bridge.getUID());
        boolean requested = bridge.refreshClimateSensorsNow();
        return Map.of("success", requested, "message",
                requested ? "Climate sensor refresh requested" : "Failed to request climate sensor refresh");
    }

    @RuleAction(label = "Request MFA Code", description = "Request a new Verisure MFA verification code.")
    public @ActionOutputs({ @ActionOutput(name = "success", label = "Success", type = "java.lang.Boolean"),
            @ActionOutput(name = "message", label = "Message", type = "java.lang.String") }) Map<String, Object> requestMfa() {
        VerisureBridgeHandler bridge = handler;
        if (bridge == null) {
            logger.warn("VerisureBridgeHandler is not set; cannot request MFA");
            return Map.of("success", false, "message", "Bridge handler is not available");
        }
        logger.debug("Action 'requestMfa' invoked on bridge {}", bridge.getUID());
        boolean ok = bridge.requestMfa();
        return Map.of("success", ok, "message", bridge.getAuthStatusMessage());
    }

    @RuleAction(label = "Submit MFA Code", description = "Submit a Verisure MFA verification code and trust this device.")
    public @ActionOutputs({ @ActionOutput(name = "success", label = "Success", type = "java.lang.Boolean"),
            @ActionOutput(name = "message", label = "Message", type = "java.lang.String") }) Map<String, Object> submitMfaCode(
                    @ActionInput(name = "code", label = "Verification Code", description = "One-time verification code") @Nullable String code) {
        VerisureBridgeHandler bridge = handler;
        if (bridge == null) {
            logger.warn("VerisureBridgeHandler is not set; cannot submit MFA code");
            return Map.of("success", false, "message", "Bridge handler is not available");
        }
        if (code == null || code.isBlank()) {
            logger.warn("Cannot submit MFA code: code is missing");
            return Map.of("success", false, "message", "Verification code is required");
        }
        logger.debug("Action 'submitMfaCode' invoked on bridge {}", bridge.getUID());
        boolean accepted = bridge.submitMfaCode(code.trim());
        return Map.of("success", accepted, "message",
                accepted ? "MFA verification succeeded" : bridge.getAuthStatusMessage());
    }

    @RuleAction(label = "Reset Authentication", description = "Clear stored Verisure trust token and session cookies and restart login.")
    public @ActionOutputs({ @ActionOutput(name = "success", label = "Success", type = "java.lang.Boolean"),
            @ActionOutput(name = "message", label = "Message", type = "java.lang.String") }) Map<String, Object> resetAuthentication() {
        VerisureBridgeHandler bridge = handler;
        if (bridge == null) {
            logger.warn("VerisureBridgeHandler is not set; cannot reset authentication");
            return Map.of("success", false, "message", "Bridge handler is not available");
        }
        logger.debug("Action 'resetAuthentication' invoked on bridge {}", bridge.getUID());
        bridge.resetAuthentication();
        return Map.of("success", true, "message", "Authentication reset");
    }

    public static Map<String, Object> refresh(ThingActions actions) {
        return ((VerisureBridgeActions) actions).refresh();
    }

    public static Map<String, Object> refreshClimateSensors(ThingActions actions) {
        return ((VerisureBridgeActions) actions).refreshClimateSensors();
    }

    public static Map<String, Object> requestMfa(ThingActions actions) {
        return ((VerisureBridgeActions) actions).requestMfa();
    }

    public static Map<String, Object> submitMfaCode(ThingActions actions, @Nullable String code) {
        return ((VerisureBridgeActions) actions).submitMfaCode(code);
    }

    public static Map<String, Object> resetAuthentication(ThingActions actions) {
        return ((VerisureBridgeActions) actions).resetAuthentication();
    }
}
