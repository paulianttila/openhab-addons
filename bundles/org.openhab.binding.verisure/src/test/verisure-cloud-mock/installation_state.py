#
# Copyright (c) 2010-2026 Contributors to the openHAB project
#
# See the NOTICE file(s) distributed with this work for additional
# information.
#
# This program and the accompanying materials are made available under the
# terms of the Eclipse Public License 2.0 which is available at
# http://www.eclipse.org/legal/epl-2.0
#
# SPDX-License-Identifier: EPL-2.0
#
"""In-memory Verisure installation state for the local MyPages cloud mock server."""

from __future__ import annotations

from datetime import datetime, timezone
import threading
import uuid


def utc_now_iso() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.000Z")


class InstallationState:
    """Thread-safe simulated Verisure MyPages installation supporting all openHAB Thing types."""

    def __init__(self, giid: str = "1234567890", alias: str = "Home", pin: str = "1234") -> None:
        self._lock = threading.Lock()
        self.giid = giid
        self.alias = alias
        self.pin = pin
        self.arm_status = "DISARMED"
        self.arm_changed_by = "Mock User"
        self.arm_changed_via = "APP"
        self.arm_date = utc_now_iso()

        self.smart_locks = {
            "LOCK 1234": {
                "deviceLabel": "LOCK 1234",
                "area": "Front Door",
                "currentLockState": "LOCKED",
                "eventTime": utc_now_iso(),
                "secureModeActive": False,
                "motorJam": False,
                "userString": "Mock User",
                "method": "APP",
                "autoLockEnabled": True,
                "voiceLevel": "NORMAL",
                "volume": "LOW",
            }
        }
        self.smart_plugs = {
            "PLUG 1111": {
                "deviceLabel": "PLUG 1111",
                "area": "Living Room",
                "currentState": "OFF",
                "icon": "LAMP",
                "isHazardous": False,
            }
        }
        self.climates = [
            {
                "device": {
                    "deviceLabel": "SMOKE 1111",
                    "area": "Hallway",
                    "gui": {"label": "SMOKE2", "__typename": "DeviceGui"},
                    "__typename": "Device",
                },
                "humidityEnabled": True,
                "humidityTimestamp": utc_now_iso(),
                "humidityValue": 45.5,
                "temperatureTimestamp": utc_now_iso(),
                "temperatureValue": 21.4,
                "thresholds": [
                    {
                        "sensorType": "TEMPERATURE",
                        "min": 15.0,
                        "max": 30.0,
                        "minActive": True,
                        "maxActive": False,
                        "__typename": "ClimateThreshold",
                    }
                ],
                "__typename": "Climate",
            },
            {
                "device": {
                    "deviceLabel": "WATER 3333",
                    "area": "Kitchen Sink",
                    "gui": {"label": "WATER1", "__typename": "DeviceGui"},
                    "__typename": "Device",
                },
                "humidityEnabled": False,
                "humidityTimestamp": None,
                "humidityValue": 0.0,
                "temperatureTimestamp": utc_now_iso(),
                "temperatureValue": 19.8,
                "thresholds": [],
                "__typename": "Climate",
            },
            {
                "device": {
                    "deviceLabel": "SIREN 5555",
                    "area": "Living Room",
                    "gui": {"label": "SIREN1", "__typename": "DeviceGui"},
                    "__typename": "Device",
                },
                "humidityEnabled": True,
                "humidityTimestamp": utc_now_iso(),
                "humidityValue": 43.0,
                "temperatureTimestamp": utc_now_iso(),
                "temperatureValue": 22.1,
                "thresholds": [],
                "__typename": "Climate",
            },
            {
                "device": {
                    "deviceLabel": "NIGHT 6666",
                    "area": "Bedroom",
                    "gui": {"label": "VOICEBOX1", "__typename": "DeviceGui"},
                    "__typename": "Device",
                },
                "humidityEnabled": False,
                "humidityTimestamp": None,
                "humidityValue": 0.0,
                "temperatureTimestamp": utc_now_iso(),
                "temperatureValue": 20.5,
                "thresholds": [],
                "__typename": "Climate",
            },
        ]
        self.door_windows = [
            {
                "device": {
                    "deviceLabel": "DW 2222",
                    "area": "Balcony Door",
                    "__typename": "Device",
                },
                "type": "DOOR",
                "state": "CLOSE",
                "wired": False,
                "reportTime": utc_now_iso(),
                "__typename": "DoorWindow",
            }
        ]
        self.events = [
            {
                "device": {
                    "deviceLabel": "LOCK 1234",
                    "area": "Front Door",
                    "gui": {"label": "YALE", "__typename": "DeviceGui"},
                    "__typename": "Device",
                },
                "gatewayArea": "Hallway",
                "eventType": "LA",
                "eventCategory": "LOCK",
                "eventSource": "APP",
                "eventId": "100001",
                "eventTime": utc_now_iso(),
                "userName": "Mock User",
                "armState": self.arm_status,
                "userType": "OWNER",
                "climateValue": None,
                "sensorType": None,
                "eventCount": 1,
                "__typename": "EventLogEntry",
            }
        ]
        self.dry_run_transactions: dict[str, dict] = {}

    def handle_graphql(self, operation_name: str, variables: dict, query: str = "") -> dict:
        with self._lock:
            if operation_name == "AccountInstallations":
                return {
                    "data": {
                        "account": {
                            "owainstallations": [
                                {
                                    "giid": self.giid,
                                    "alias": self.alias,
                                    "type": "RESIDENTIAL",
                                    "subsidiary": "SE",
                                    "dealerId": "SE",
                                    "__typename": "OwaInstallation",
                                }
                            ],
                            "__typename": "Account",
                        }
                    }
                }

            if operation_name == "InstallationInfo":
                return {
                    "data": {
                        "installation": {
                            "vacationMode": {
                                "active": False,
                                "fromDate": None,
                                "toDate": None,
                                "__typename": "VacationMode",
                            },
                            "firmware": {
                                "status": {
                                    "latestFirmware": "2.4.0",
                                    "gateways": [
                                        {
                                            "deviceLabel": "GW 9999",
                                            "reportedRunningFirmware": "2.4.0",
                                            "__typename": "GatewayFirmware",
                                        }
                                    ],
                                    "__typename": "FirmwareStatus",
                                },
                                "__typename": "Firmware",
                            },
                            "__typename": "Installation",
                        }
                    }
                }

            if operation_name == "ArmState":
                return {
                    "data": {
                        "installation": {
                            "armState": {
                                "type": "ARM_STATE",
                                "statusType": self.arm_status,
                                "date": self.arm_date,
                                "name": self.arm_changed_by,
                                "changedVia": self.arm_changed_via,
                                "allowedForFirstLine": True,
                                "allowed": True,
                                "errorCodes": [],
                                "__typename": "ArmState",
                            },
                            "__typename": "Installation",
                        }
                    }
                }

            if operation_name in ("armAway", "armHome", "disarm"):
                if variables.get("code") != self.pin:
                    return {"errors": [{"message": "Invalid PIN", "data": {"errorMessage": "Invalid PIN"}}]}
                mapping = {
                    "armAway": ("ARMED_AWAY", "armStateArmAway"),
                    "armHome": ("ARMED_HOME", "armStateArmHome"),
                    "disarm": ("DISARMED", "armStateDisarm"),
                }
                new_state, field_name = mapping[operation_name]
                self.arm_status = new_state
                self.arm_date = utc_now_iso()
                return {"data": {field_name: True}}

            if operation_name == "ArmStateDryRun":
                tx_id = str(uuid.uuid4())
                self.dry_run_transactions[tx_id] = {"status": "DONE", "violations": []}
                return {"data": {"armStateDryRun": tx_id}}

            if operation_name == "ArmStateDryRunStatus":
                tx = self.dry_run_transactions.get(
                    variables.get("transactionId", ""), {"status": "DONE", "violations": []}
                )
                return {
                    "data": {
                        "installation": {
                            "armState": {
                                "dryRunStatus": {
                                    "status": {"status": tx["status"]},
                                    "result": {"deviceViolations": tx["violations"]},
                                }
                            }
                        }
                    }
                }

            # MyPages uses operationName="DoorLock" for both the doorlocks query and the DoorLock mutation
            if operation_name == "DoorLock" and "input" not in variables and not query.lstrip().startswith("mutation"):
                locks = [
                    {
                        "device": {
                            "deviceLabel": lock["deviceLabel"],
                            "area": lock["area"],
                            "__typename": "Device",
                        },
                        "currentLockState": lock["currentLockState"],
                        "eventTime": lock["eventTime"],
                        "secureModeActive": lock["secureModeActive"],
                        "motorJam": lock["motorJam"],
                        "userString": lock["userString"],
                        "method": lock["method"],
                        "__typename": "Doorlock",
                    }
                    for lock in self.smart_locks.values()
                ]
                return {"data": {"installation": {"doorlocks": locks, "__typename": "Installation"}}}

            if operation_name in ("DoorLock", "DoorUnlock"):
                code = (variables.get("input") or {}).get("code")
                if code != self.pin:
                    return {"errors": [{"message": "Invalid PIN", "data": {"errorMessage": "Invalid PIN"}}]}
                label = variables.get("deviceLabel", "")
                lock = self._find_lock(label)
                if lock is not None:
                    lock["currentLockState"] = "LOCKED" if operation_name == "DoorLock" else "UNLOCKED"
                    lock["eventTime"] = utc_now_iso()
                    return {"data": {operation_name: True}}
                return {"errors": [{"message": "Unknown lock", "data": {"errorMessage": "Unknown lock"}}]}

            if operation_name == "DoorLockConfiguration":
                configs = [
                    {
                        "device": {"deviceLabel": lock["deviceLabel"], "__typename": "Device"},
                        "configuration": {
                            "autoLockEnabled": lock["autoLockEnabled"],
                            "voiceLevel": lock["voiceLevel"],
                            "volume": lock["volume"],
                            "__typename": "YaleLockConfiguration",
                        },
                        "__typename": "SmartLock",
                    }
                    for lock in self.smart_locks.values()
                ]
                return {"data": {"installation": {"smartLocks": configs, "__typename": "Installation"}}}

            if operation_name == "DoorLockUpdateConfig":
                label = variables.get("deviceLabel", "")
                inp = variables.get("input") or {}
                lock = self._find_lock(label)
                if lock is not None:
                    for key in ("autoLockEnabled", "voiceLevel", "volume"):
                        if key in inp:
                            lock[key] = inp[key]
                    return {"data": {"DoorLockUpdateConfig": True}}
                return {"errors": [{"message": "Unknown lock", "data": {"errorMessage": "Unknown lock"}}]}

            if operation_name == "Climate":
                return {"data": {"installation": {"climates": self.climates, "__typename": "Installation"}}}

            if operation_name == "DoorWindow":
                return {"data": {"installation": {"doorWindows": self.door_windows, "__typename": "Installation"}}}

            if operation_name == "SmartPlug":
                plugs = [
                    {
                        "device": {
                            "deviceLabel": p["deviceLabel"],
                            "area": p["area"],
                            "gui": {"support": "ENABLED", "label": "SMARTPLUG", "__typename": "DeviceGui"},
                            "__typename": "Device",
                        },
                        "currentState": p["currentState"],
                        "icon": p["icon"],
                        "isHazardous": p["isHazardous"],
                        "__typename": "SmartPlug",
                    }
                    for p in self.smart_plugs.values()
                ]
                return {"data": {"installation": {"smartplugs": plugs, "__typename": "Installation"}}}

            if operation_name in ("UpdateState", "SmartPlugSetState"):
                label = variables.get("deviceLabel", "")
                plug = self._find_plug(label)
                if plug is not None:
                    plug["currentState"] = "ON" if variables.get("state") else "OFF"
                    return {"data": {"SmartPlugSetState": True}}
                return {"errors": [{"message": "Unknown smart plug", "data": {"errorMessage": "Unknown smart plug"}}]}

            if operation_name == "Broadband":
                return {
                    "data": {
                        "installation": {
                            "broadband": {
                                "testDate": utc_now_iso(),
                                "isBroadbandConnected": True,
                                "__typename": "Broadband",
                            },
                            "__typename": "Installation",
                        }
                    }
                }

            if operation_name == "userTrackings":
                return {
                    "data": {
                        "installation": {
                            "userTrackings": [
                                {
                                    "isCallingUser": True,
                                    "webAccount": "mock@example.com",
                                    "status": "ACTIVE",
                                    "xbnContactId": "1",
                                    "currentLocationName": "Home",
                                    "deviceId": "phone-1",
                                    "name": "Mock User",
                                    "currentLocationTimestamp": utc_now_iso(),
                                    "deviceName": "iPhone",
                                    "currentLocationId": "HOME",
                                    "__typename": "UserTracking",
                                }
                            ],
                            "__typename": "Installation",
                        }
                    }
                }

            if operation_name == "EventLog":
                pagesize = int(variables.get("pagesize", 15))
                return {
                    "data": {
                        "installation": {
                            "eventLog": {
                                "moreDataAvailable": False,
                                "pagedList": self.events[:pagesize],
                                "__typename": "EventLog",
                            },
                            "__typename": "Installation",
                        }
                    }
                }

            if operation_name == "communicationState":
                now = utc_now_iso()
                return {
                    "data": {
                        "installation": {
                            "communicationState": [
                                {
                                    "hardwareCarrierType": "ETH",
                                    "result": "OK",
                                    "mediaType": "UDP",
                                    "device": {
                                        "deviceLabel": "GW 9999",
                                        "area": "Hallway",
                                        "gui": {"label": "GW-VBOX", "__typename": "DeviceGui"},
                                        "__typename": "Device",
                                    },
                                    "testDate": now,
                                    "__typename": "CommunicationState",
                                },
                                {
                                    "hardwareCarrierType": "GSM",
                                    "result": "OK",
                                    "mediaType": "SMS",
                                    "device": {
                                        "deviceLabel": "GW 9999",
                                        "area": "Hallway",
                                        "gui": {"label": "GW-VBOX", "__typename": "DeviceGui"},
                                        "__typename": "Device",
                                    },
                                    "testDate": now,
                                    "__typename": "CommunicationState",
                                },
                            ],
                            "__typename": "Installation",
                        }
                    }
                }

            if operation_name == "Mouse":
                return {"data": {"installation": {"mice": [], "__typename": "Installation"}}}

            if operation_name == "SystemHealth":
                return {"data": {"installation": {"systemHealthAlerts": [], "__typename": "Installation"}}}

            if operation_name == "BatteryStatus":
                return {
                    "data": {
                        "installation": {
                            "deviceBatteryLifeCycle": {
                                "devices": [
                                    {
                                        "device": {"deviceLabel": "LOCK 1234", "__typename": "Device"},
                                        "status": "OK",
                                        "predictionData": {"estimatedBatteryPercentage": 85, "__typename": "Prediction"},
                                        "__typename": "BatteryDevice",
                                    }
                                ],
                                "__typename": "BatteryLifeCycle",
                            },
                            "__typename": "Installation",
                        }
                    }
                }

            if operation_name == "RefreshClimateSensorValues":
                return {"data": {"ClimateRefreshSensorValues": True}}

            if operation_name == "updateThresholdsSettings":
                return {"data": {"updateThresholdsSettings": True}}

            return {
                "errors": [
                    {
                        "message": f"Unsupported operation: {operation_name}",
                        "data": {"errorCode": "GRAPHQL_VALIDATION_FAILED"},
                    }
                ]
            }

    def _find_lock(self, label: str) -> dict | None:
        if label in self.smart_locks:
            return self.smart_locks[label]
        normalized = "".join(ch for ch in label if ch.isalnum())
        for key, lock in self.smart_locks.items():
            if "".join(ch for ch in key if ch.isalnum()) == normalized:
                return lock
        return None

    def _find_plug(self, label: str) -> dict | None:
        if label in self.smart_plugs:
            return self.smart_plugs[label]
        normalized = "".join(ch for ch in label if ch.isalnum())
        for key, plug in self.smart_plugs.items():
            if "".join(ch for ch in key if ch.isalnum()) == normalized:
                return plug
        return None
