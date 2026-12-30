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
package org.openhab.binding.verisure.internal.discovery;

import static org.openhab.binding.verisure.internal.VerisureBindingConstants.*;

import java.util.Collection;
import java.util.Map;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.verisure.internal.VerisureHandlerFactory;
import org.openhab.binding.verisure.internal.VerisureSession;
import org.openhab.binding.verisure.internal.VerisureThingConfiguration;
import org.openhab.binding.verisure.internal.dto.VerisureThingDTO;
import org.openhab.binding.verisure.internal.handler.VerisureBridgeHandler;
import org.openhab.core.config.discovery.AbstractThingHandlerDiscoveryService;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The discovery service, notified automatically in the background by push notifications from
 * {@link VerisureSession} as well as on manual Inbox scans.
 *
 * @author Jarle Hjortland - Initial contribution
 * @author Jan Gustafsson - Further development
 * @author Pauli Anttila - Background push discovery and human-readable labels
 */
@Component(scope = ServiceScope.PROTOTYPE, service = VerisureThingDiscoveryService.class)
@NonNullByDefault
public class VerisureThingDiscoveryService extends AbstractThingHandlerDiscoveryService<VerisureBridgeHandler> {

    private static final int SEARCH_TIME_SECONDS = 60;
    private static final Map<ThingTypeUID, String> THING_TYPE_LABELS = Map.ofEntries(
            Map.entry(THING_TYPE_ALARM, "Verisure Alarm"), Map.entry(THING_TYPE_SMARTLOCK, "Verisure SmartLock"),
            Map.entry(THING_TYPE_SMARTPLUG, "Verisure SmartPlug"),
            Map.entry(THING_TYPE_SMOKEDETECTOR, "Verisure Smoke Detector"),
            Map.entry(THING_TYPE_WATERDETECTOR, "Verisure Water Detector"),
            Map.entry(THING_TYPE_SIREN, "Verisure Siren"),
            Map.entry(THING_TYPE_NIGHT_CONTROL, "Verisure Night Control"),
            Map.entry(THING_TYPE_DOORWINDOW, "Verisure Door/Window Sensor"),
            Map.entry(THING_TYPE_USERPRESENCE, "Verisure User Presence"),
            Map.entry(THING_TYPE_BROADBAND_CONNECTION, "Verisure Broadband Connection"),
            Map.entry(THING_TYPE_MICE_DETECTION, "Verisure Mice Detector"),
            Map.entry(THING_TYPE_EVENT_LOG, "Verisure Event Log"), Map.entry(THING_TYPE_GATEWAY, "Verisure Gateway"));

    private final Logger logger = LoggerFactory.getLogger(VerisureThingDiscoveryService.class);
    private final Consumer<VerisureThingDTO> pushDiscoveryListener = this::onThingAddedInternal;
    private @NonNullByDefault({}) ThingUID bridgeUID;

    public VerisureThingDiscoveryService() {
        super(VerisureBridgeHandler.class, VerisureHandlerFactory.SUPPORTED_THING_TYPES, SEARCH_TIME_SECONDS, true);
    }

    @Override
    protected void startBackgroundDiscovery() {
        logger.debug("Starting Verisure background discovery");
        thingHandler.setDiscoveryListener(pushDiscoveryListener);
        discoverFromSessionCache();
    }

    @Override
    protected void stopBackgroundDiscovery() {
        logger.debug("Stopping Verisure background discovery");
        thingHandler.setDiscoveryListener(null);
    }

    @Override
    public void startScan() {
        logger.debug("VerisureThingDiscoveryService:startScan");
        removeOlderResults(getTimestampOfLastScan());
        discoverFromSessionCache();
    }

    @Override
    public void dispose() {
        thingHandler.setDiscoveryListener(null);
        super.dispose();
    }

    @Override
    public void initialize() {
        bridgeUID = thingHandler.getUID();
        super.initialize();
    }

    private void discoverFromSessionCache() {
        VerisureSession session = thingHandler.getSession();
        if (session != null) {
            Collection<VerisureThingDTO> verisureThings = session.getVerisureThings();
            verisureThings.forEach(thing -> {
                logger.debug("Discovered thing: {}", thing);
                onThingAddedInternal(thing);
            });
        }
    }

    private void onThingAddedInternal(VerisureThingDTO thing) {
        logger.debug("VerisureThingDiscoveryService:OnThingAddedInternal");
        ThingTypeUID thingTypeUID = thing.getThingTypeUID();
        if (THING_TYPE_BRIDGE.equals(thingTypeUID)) {
            return;
        }
        String deviceId = thing.getDeviceId();
        if (deviceId.isBlank()) {
            return;
        }
        ThingUID currentBridgeUID = this.bridgeUID != null ? this.bridgeUID : thingHandler.getUID();
        if (currentBridgeUID == null) {
            return;
        }
        String normalizedDeviceId = VerisureThingConfiguration.normalizeDeviceId(deviceId);
        ThingUID thingUID = new ThingUID(thingTypeUID, currentBridgeUID, normalizedDeviceId);
        String label = buildDiscoveryLabel(thingTypeUID, thing.getLocation(), thing.getSiteName(), deviceId);
        DiscoveryResult discoveryResult = DiscoveryResultBuilder.create(thingUID).withBridge(currentBridgeUID)
                .withLabel(label).withProperty(VerisureThingConfiguration.DEVICE_ID_LABEL, deviceId)
                .withRepresentationProperty(VerisureThingConfiguration.DEVICE_ID_LABEL).build();
        logger.debug("thinguid: {}, bridge {}, label {}", thingUID, currentBridgeUID, label);
        thingDiscovered(discoveryResult);
    }

    public static String buildDiscoveryLabel(ThingTypeUID thingTypeUID, @Nullable String location,
            @Nullable String siteName, String deviceId) {
        String typeLabel = THING_TYPE_LABELS.getOrDefault(thingTypeUID, "Verisure " + thingTypeUID.getId());

        StringBuilder sb = new StringBuilder(typeLabel);
        if (location != null && !location.isBlank()) {
            sb.append(" - ").append(location.trim());
        } else if (siteName != null && !siteName.isBlank()) {
            sb.append(" - ").append(siteName.trim());
        } else {
            sb.append(" (").append(deviceId).append(')');
        }
        if (location != null && !location.isBlank() && siteName != null && !siteName.isBlank()) {
            sb.append(" (").append(siteName.trim()).append(')');
        }
        return sb.toString();
    }
}
