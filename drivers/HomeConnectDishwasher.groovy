/**
 *  Home Connect Dishwasher v3 Driver
 *
 *  Copyright 2026 Craig Dewar
 *
 *  Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 *  in compliance with the License. You may obtain a copy of the License at:
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software distributed under the License is distributed
 *  on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License
 *  for the specific language governing permissions and limitations under the License.
 *
 *  ===========================================================================================================
 *  DRIVER OVERVIEW
 *  ===========================================================================================================
 *  
 *  This driver represents a Home Connect dishwasher appliance. It receives real-time events from the
 *  Stream Driver (via the parent app) and provides commands to control the dishwasher.
 *  
 *  Event Flow:
 *  -----------
 *  Stream Driver → parent.handleApplianceEvent() → parseEvent() → sendEvent() → attribute update
 *  
 *  Command Flow:
 *  -------------
 *  User command → parent.startProgram() → Stream Driver → Home Connect API
 *  
 *  Internal Commands (z_ prefix):
 *  ------------------------------
 *  Commands prefixed with z_ are called by the parent app to pass data to the driver.
 *  They are not intended for user interaction and are grouped at the bottom of the command list.
 *  
 *  Debugging:
 *  ----------
 *  Enable "Debug Logging" in preferences to capture detailed event information.
 *  Use "dumpState" command to output all current attribute values.
 *  Use "getDiscoveredKeys" to see all event keys received from your appliance.
 *  Check "lastUnhandledEvent" attribute for events not yet supported by this driver.
 *  
 *  ===========================================================================================================
 *
 *  Version History:
 *  ----------------
 *  3.0.0  2026-01-07  Initial v3 architecture with parseEvent() pattern
 *  3.0.1  2026-01-08  Added PushableButton capability for cycle complete notifications
 *                     Added jsonState attribute for Node-RED integration
 *                     Added lastAlert/lastAlertTime for alert tracking
 *                     Added lastCommandStatus for command feedback
 *  3.0.2  2026-01-08  Added lastProgram tracking and default program support
 *                     Made program parameter optional in startProgram/startProgramDelayed
 *                     Added simple start() command for automation
 *                     Updated program dropdown with friendly names (Heavy, Normal, etc.)
 *  3.0.3  2026-01-09  Fixed start command definition for Hubitat compatibility
 *  3.0.4  2026-01-14  Enhanced debugging for remote troubleshooting
 *                     Added dumpState, getDiscoveredKeys commands
 *                     Added lastUnhandledEvent, recentEvents tracking
 *                     Added raw event logging option
 *  3.0.5  2026-01-18  Added interiorLight attribute for premium dishwashers (Thermador, etc.)
 *                     Handles BSH.Common.Status.InteriorIlluminationActive event
 *  3.1.0  2026-01-21  Hardened code with comprehensive error handling and input validation
 *                     Added safe JSON parsing with error handling (prevents crashes on malformed data)
 *                     Added safe type casting with validation (prevents ClassCastException)
 *                     Added bounds checking for all substring operations
 *                     Added null validation in API callbacks and list iterations
 *                     Significantly improved stability and fault tolerance
 *  3.1.1  2026-01-23  Added handler for BSH.Common.Event.ProgramFinished event
 *                     Eliminates "UNHANDLED SIGNIFICANT EVENT" messages for program completion
 *  3.1.2  2026-01-23  Improved default program selection logic
 *                     Now prefers "Auto" over "Normal/Eco50" as the default program
 *                     Falls back to active/running program if available
 *                     Better handles dishwashers that don't support Normal/Eco50 programs
 *  3.1.3  2026-01-28  Added handler for BSH.Common.Event.ProgramAborted event
 *                     Eliminates "UNHANDLED SIGNIFICANT EVENT" messages for program abort
 *  3.1.4  2026-02-06  Fixed cyclePhase and activeProgram not clearing when cycle completes
 *                     cyclePhase now shows "Idle" when dishwasher is Ready/Inactive
 *                     activeProgram now clears to "None" when cycle ends
 *                     Improves automation reliability for webCoRE and Rule Machine
 *  3.1.5  2026-02-06  Initialize RinseAidNearlyEmpty and SaltNearlyEmpty attributes to "Off"
 *                     Attributes now visible immediately instead of waiting for first event
 *                     Existing users can run Initialize to populate these attributes
 *                     Fixed getDefaultProgram() to skip "None" as a valid activeProgram
 *  3.1.6  2026-02-20  Fixed jsonState showing stale values after status refresh
 *                     sendEvent() may not persist before device.currentValue() is read
 *                     Batch operations (z_parseStatus, z_parseSettings, z_parseActiveProgram)
 *                     now defer JSON state update to ensure all events have persisted
 *                     Fixed z_parseActiveProgram not updating jsonState at all
 *  3.1.7  2026-02-20  Auto-initialize on driver code update
 *                     updated() now detects version change and calls initialize()
 *                     Eliminates need to manually click Initialize after HPM update
 *                     Added elapsed time calculation when appliance doesn't send it via SSE
 *                     Tracks program start time and calculates elapsed = now() - startTime
 *                     Appliances that do send ElapsedProgramTime still use the real value
 *  3.1.8  2026-02-20  Fixed elapsed time not populating when driver updated mid-cycle
 *                     Back-calculates programStartTime from progress% and remaining time
 *                     Handles edge case where OperationState is already "Run" at init
 *  3.1.10 2026-02-21  Local timer ticker: updates elapsed/remaining time (and formatted
 *                     versions) every 60s while running, so dashboards stay current even
 *                     when Home Connect stops sending status events mid-cycle.
 *                     Split Finished vs Ready/Inactive handling: finalizeProgramState()
 *                     preserves final elapsed time, sets progress=100%, and immediately
 *                     updates cyclePhase/friendlyStatus (no deferred-only update).
 *                     resetProgramState() now also sets cyclePhase=Idle, friendlyStatus=Ready.
 *  3.1.11 2026-02-21  Fixed remainingProgramTime not updating during cycle
 *                     API doesn't send RemainingProgramTime SSE events until final minutes
 *                     Now fetches active program via REST when cycle starts (Run transition)
 *                     Added estimation from elapsed time + progress% as fallback
 *                     Added isStateChange:true to remaining time sendEvent calls
 *                     Added debug logging around remaining time updates for diagnostics
 *  3.1.9  2026-02-20  Fixed derived states not updating when operationState is null
 *                     Infers Run state from active timing values (progress > 0, remaining > 0)
 *                     Seeds programStartTime from derived state when missing
 *                     Deferred jsonState and derived state updates for SSE events
 *                     Ensures sendEvent values persist before device.currentValue() is read
 *  3.1.12 2026-03-12  Added Ambient Light (Emotion Light) support for Siemens dishwashers
 *                     Handles AmbientLightEnabled, AmbientLightBrightness, AmbientLightColor
 *                     Previously logged as "Unhandled event" on SX878D26PE and similar models
 *  3.1.13 2026-12-02  Added handlers for Dishcare.Dishwasher.Event.RinseAidLack and SaltLack
 *                     (sent by some Bosch models when the reservoir is fully empty)
 *                     New attributes: RinseAidLack, SaltLack
 *                     Pushes button 3 / 2 once when the event first turns Present
 *                     Previously logged as "UNHANDLED SIGNIFICANT EVENT" every ~2 minutes
 *  3.1.14 2026-12-28  jsonState is now opt-in via the Home Connect Integration app setting
 *                     "Publish jsonState (for Node-RED)" - cleared when off
 *                     Removed lastUpdate from jsonState so it only creates an event on real changes
 *                     Added "Enable descriptionText logging" preference (default on)
 *                     UNHANDLED SIGNIFICANT EVENT logged at info once per key, then debug
 *                     Removed isStateChange:true from remainingProgramTime(/Formatted) so
 *                     Hubitat skips unchanged values (pushed button events keep it)
 *                     Added "Progress update step" (1/5/10%) and "Remaining/elapsed time update
 *                     interval" (every update/5/10/15 min) preferences; defaults keep current behavior
 */

import groovy.json.JsonSlurper
import groovy.transform.Field

metadata {
    definition(name: "Home Connect Dishwasher v3", namespace: "craigde", author: "Craig Dewar") {

        // Standard capabilities
        capability "Actuator"
        capability "Initialize"
        capability "Refresh"
        capability "Switch"
        capability "ContactSensor"      // Door state (open/closed)
        capability "Sensor"
        capability "Configuration"
        capability "PushableButton"     // For cycle complete notifications

        // =====================================================================
        // USER-FACING COMMANDS
        // =====================================================================
        
        command "getAvailablePrograms"
        
        command "start"
        
        command "startProgram", [
            [name: "Program", type: "ENUM", constraints: [
                // Common friendly names (US/international)
                "Heavy", "Auto", "Normal", "Delicate", "Express", 
                "Rinse", "Machine Care",
                // European technical names
                "Auto1", "Auto2", "Auto3",
                "Eco50", "Quick45", "Quick65",
                "Intensiv70", "Intensiv45",
                "NightWash", "Glas40", "GlassCare",
                "MachineCare", "PreRinse",
                "-- Or use startProgramByKey --"
            ], description: "Leave empty to use last program"]
        ]
        
        command "startProgramByKey", [
            [name: "Program Key*", type: "STRING", description: "e.g., Dishcare.Dishwasher.Program.Eco50"]
        ]
        
        command "startProgramDelayed", [
            [name: "Delay (minutes)*", type: "NUMBER"],
            [name: "Program", type: "ENUM", constraints: [
                // Common friendly names (US/international)
                "Heavy", "Auto", "Normal", "Delicate", "Express", 
                "Rinse", "Machine Care",
                // European technical names
                "Auto1", "Auto2", "Auto3",
                "Eco50", "Quick45", "Quick65",
                "Intensiv70", "Intensiv45",
                "NightWash", "Glas40", "GlassCare",
                "MachineCare", "PreRinse"
            ], description: "Leave empty to use last program"]
        ]
        
        command "stopProgram"
        
        command "setPower", [
            [name: "State*", type: "ENUM", constraints: ["on", "off"]]
        ]
        
        command "setProgramOption", [
            [name: "Option Key*", type: "STRING"],
            [name: "Value*", type: "STRING"]
        ]

        // =====================================================================
        // DEBUGGING COMMANDS
        // =====================================================================
        
        command "dumpState", [[name: "description", description: "Logs all current attribute values to help with troubleshooting"]]
        command "getDiscoveredKeys", [[name: "description", description: "Shows all event keys received from your appliance"]]
        command "clearDiscoveredKeys", [[name: "description", description: "Clears the list of discovered event keys"]]
        command "getRecentEvents", [[name: "count", type: "NUMBER", description: "Number of recent events to display (default 10)"]]

        // =====================================================================
        // ATTRIBUTES - Status
        // =====================================================================
        
        attribute "operationState", "string"        // Ready, Run, Finished, etc.
        attribute "doorState", "string"             // Open, Closed
        attribute "powerState", "string"            // On, Off, Standby
        attribute "friendlyStatus", "string"        // Human-readable status

        // =====================================================================
        // ATTRIBUTES - Program & Progress
        // =====================================================================
        
        attribute "activeProgram", "string"         // Currently running program
        attribute "selectedProgram", "string"       // Selected but not started
        attribute "programProgress", "number"       // 0-100 percent
        attribute "progressBar", "string"           // "45%"
        attribute "cyclePhase", "string"            // Idle, Prewash, Wash, Rinse, Dry, Complete

        // =====================================================================
        // ATTRIBUTES - Timing
        // =====================================================================
        
        attribute "remainingProgramTime", "number"              // Seconds remaining
        attribute "remainingProgramTimeFormatted", "string"     // "01:23" or "~01:23" if estimated
        attribute "remainingProgramTimeIsEstimated", "string"   // "true"/"false" - appliance estimate vs known
        attribute "elapsedProgramTime", "number"                // Seconds elapsed
        attribute "elapsedProgramTimeFormatted", "string"       // "00:45"
        attribute "estimatedEndTimeFormatted", "string"         // "3:45 PM"
        attribute "startInRelative", "string"                   // Delayed start time

        // =====================================================================
        // ATTRIBUTES - Control State
        // =====================================================================
        
        attribute "remoteControlStartAllowed", "string"
        attribute "remoteControlActive", "string"
        attribute "localControlActive", "string"

        // =====================================================================
        // ATTRIBUTES - Dishwasher Options
        // =====================================================================
        
        attribute "IntensivZone", "string"
        attribute "BrillianceDry", "string"
        attribute "VarioSpeedPlus", "string"
        attribute "SilenceOnDemand", "string"
        attribute "HalfLoad", "string"
        attribute "ExtraDry", "string"
        attribute "HygienePlus", "string"
        attribute "interiorLight", "enum", ["on", "off"]

        // Ambient Light (Emotion Light) - Siemens premium dishwashers
        attribute "ambientLightEnabled", "string"       // true/false
        attribute "ambientLightBrightness", "number"    // 0-100 percent
        attribute "ambientLightColor", "string"         // Color name (e.g., "white")

        // =====================================================================
        // ATTRIBUTES - Forecasts
        // =====================================================================

        attribute "waterForecast", "number"              // Estimated water usage (liters)
        attribute "energyForecast", "number"             // Estimated energy usage (percent relative to rated)

        // =====================================================================
        // ATTRIBUTES - Events & Alerts
        // =====================================================================
        
        attribute "RinseAidNearlyEmpty", "string"
        attribute "SaltNearlyEmpty", "string"
        attribute "RinseAidLack", "string"          // Rinse aid reservoir empty
        attribute "SaltLack", "string"              // Salt reservoir empty
        attribute "lastAlert", "string"             // Most recent alert message
        attribute "lastAlertTime", "string"         // When the alert occurred

        // =====================================================================
        // ATTRIBUTES - Integration Support
        // =====================================================================
        
        attribute "jsonState", "string"             // JSON blob of all state for Node-RED
        attribute "lastCommandStatus", "string"     // Success/failure of last command

        // =====================================================================
        // ATTRIBUTES - Debugging
        // =====================================================================
        
        attribute "lastUnhandledEvent", "string"        // Most recent unhandled event key=value
        attribute "lastUnhandledEventTime", "string"    // When it occurred
        attribute "lastCommandSent", "string"           // Last command sent to API
        attribute "lastCommandTime", "string"           // When command was sent
        attribute "discoveredKeysCount", "number"       // Count of unique event keys seen

        // =====================================================================
        // ATTRIBUTES - Lists & Meta
        // =====================================================================
        
        attribute "availableProgramsList", "string"
        attribute "availableOptionsList", "string"
        attribute "lastProgram", "string"           // Last program used (for defaults)
        attribute "driverVersion", "string"
        attribute "eventStreamStatus", "string"
        attribute "eventPresentState", "string"

        // =====================================================================
        // INTERNAL COMMANDS (z_ prefix)
        // Called by parent app - not for direct user interaction
        // =====================================================================
        
        command "z_parseStatus", [[name: "json", type: "STRING"]]
        command "z_parseSettings", [[name: "json", type: "STRING"]]
        command "z_parseAvailablePrograms", [[name: "json", type: "STRING"]]
        command "z_parseAvailableOptions", [[name: "json", type: "STRING"]]
        command "z_parseActiveProgram", [[name: "json", type: "STRING"]]
        command "z_updateEventStreamStatus", [[name: "status", type: "STRING"]]
        command "z_updateEventPresentState", [[name: "state", type: "STRING"]]
        command "z_deviceLog", [[name: "level", type: "STRING"], [name: "msg", type: "STRING"]]
    }

    preferences {
        input name: "progressStep", type: "enum", title: "Progress update step",
              options: [["1": "Every 1%"], ["5": "Every 5%"], ["10": "Every 10%"]], defaultValue: "1",
              description: "How often programProgress/progressBar update during a cycle. 0% and 100% are always sent."
        input name: "timingInterval", type: "enum", title: "Remaining/elapsed time update interval",
              options: [["0": "Every update"], ["5": "Every 5 minutes"], ["10": "Every 10 minutes"], ["15": "Every 15 minutes"]], defaultValue: "0",
              description: "Fewer events, but rules that trigger on remaining time can fire up to this much later. Zero and the finish are always sent."
        input name: "txtEnable", type: "bool", title: "Enable descriptionText logging", defaultValue: true,
              description: "Info-level messages such as cycle complete and button pushes. Turn off to keep the logs quiet."
        input name: "debugLogging", type: "bool", title: "Enable debug logging", defaultValue: false,
              description: "Enable detailed logging for troubleshooting"
        input name: "traceLogging", type: "bool", title: "Enable trace logging", defaultValue: false,
              description: "Enable verbose trace logging (very detailed, may impact performance)"
        input name: "logRawEvents", type: "bool", title: "Log raw events", defaultValue: false,
              description: "Log complete raw event data before parsing (useful for reporting issues)"
        input name: "maxRecentEvents", type: "number", title: "Recent events to keep", defaultValue: 20,
              description: "Number of recent events to store for troubleshooting (0 to disable)"
    }
}

/* ===========================================================================================================
   CONSTANTS
   =========================================================================================================== */

@Field static final String DRIVER_VERSION = "3.1.14"
@Field static final Integer MAX_DISCOVERED_KEYS = 100

/* ===========================================================================================================
   LIFECYCLE METHODS
   =========================================================================================================== */

def installed() {
    log.info "${device.displayName}: Installed"
    initializeState()
    sendEvent(name: "driverVersion", value: DRIVER_VERSION)
    sendEvent(name: "eventPresentState", value: "Off")

    // Initialize consumable status attributes with default values
    // These are event-based and only update when the appliance reports a change
    sendEvent(name: "RinseAidNearlyEmpty", value: "Off")
    sendEvent(name: "SaltNearlyEmpty", value: "Off")
    sendEvent(name: "RinseAidLack", value: "Off")
    sendEvent(name: "SaltLack", value: "Off")

    // Configure pushable button for notifications
    // Button 1: Cycle Complete
    // Button 2: Salt Low Alert
    // Button 3: Rinse Aid Low Alert
    // Button 4: Error Alert
    sendEvent(name: "numberOfButtons", value: 4)
}

def updated() {
    log.info "${device.displayName}: Updated"
    def previousVersion = device.currentValue("driverVersion")
    sendEvent(name: "driverVersion", value: DRIVER_VERSION)
    if (previousVersion != DRIVER_VERSION) {
        logInfo("Driver updated from ${previousVersion} to ${DRIVER_VERSION}, re-initializing")
        runIn(1, "initialize")
    }

    // Initialize state if needed
    if (state.discoveredKeys == null) {
        initializeState()
    }
}

/**
 * Initializes state variables for debugging
 */
private void initializeState() {
    if (state.discoveredKeys == null) state.discoveredKeys = [:]
    if (state.recentEvents == null) state.recentEvents = []
    if (state.programMap == null) state.programMap = [:]
    if (state.programNames == null) state.programNames = []
}

/**
 * Initializes the device by fetching current status from Home Connect
 */
def initialize() {
    resetPublishThrottle()
    logInfo("Initializing")
    sendEvent(name: "driverVersion", value: DRIVER_VERSION)
    initializeState()

    // Ensure consumable status attributes exist (for existing installations)
    if (device.currentValue("RinseAidNearlyEmpty") == null) {
        sendEvent(name: "RinseAidNearlyEmpty", value: "Off")
    }
    if (device.currentValue("SaltNearlyEmpty") == null) {
        sendEvent(name: "SaltNearlyEmpty", value: "Off")
    }
    if (device.currentValue("RinseAidLack") == null) {
        sendEvent(name: "RinseAidLack", value: "Off")
    }
    if (device.currentValue("SaltLack") == null) {
        sendEvent(name: "SaltLack", value: "Off")
    }

    parent?.initializeStatus(device)
    runIn(5, "getAvailablePrograms")
}

/**
 * Detects driver code updates (e.g. via HPM) that don't trigger updated().
 * Called from parseEvent() so the first event after an update triggers re-initialization.
 */
private void checkDriverVersion() {
    if (device.currentValue("driverVersion") != DRIVER_VERSION) {
        sendEvent(name: "driverVersion", value: DRIVER_VERSION)
        logInfo("Driver code updated to v${DRIVER_VERSION}, scheduling re-initialization")
        runIn(2, "initialize")
    }
}

/**
 * Refreshes all device data from Home Connect
 */
def refresh() {
    logInfo("Refreshing")
    sendEvent(name: "driverVersion", value: DRIVER_VERSION)
    parent?.initializeStatus(device)
    getAvailablePrograms()
}

def configure() {
    logInfo("Configuring")
    sendEvent(name: "driverVersion", value: DRIVER_VERSION)
    initializeState()
}

/* ===========================================================================================================
   DEBUGGING COMMANDS
   =========================================================================================================== */

/**
 * Dumps all current attribute values to the log
 * Useful for troubleshooting and reporting issues
 */
def dumpState() {
    logInfo("=== DEVICE STATE DUMP ===")
    logInfo("Driver Version: ${DRIVER_VERSION}")
    logInfo("Device Network ID: ${device.deviceNetworkId}")
    logInfo("")
    
    logInfo("--- Current Attributes ---")
    device.currentStates.each { attr ->
        logInfo("  ${attr.name}: ${attr.value}")
    }
    
    logInfo("")
    logInfo("--- State Variables ---")
    logInfo("  programMap keys: ${state.programMap?.keySet()?.join(', ') ?: 'none'}")
    logInfo("  programNames: ${state.programNames?.join(', ') ?: 'none'}")
    logInfo("  discoveredKeys count: ${state.discoveredKeys?.size() ?: 0}")
    logInfo("  recentEvents count: ${state.recentEvents?.size() ?: 0}")
    
    logInfo("")
    logInfo("--- Settings ---")
    logInfo("  debugLogging: ${debugLogging}")
    logInfo("  traceLogging: ${traceLogging}")
    logInfo("  logRawEvents: ${logRawEvents}")
    logInfo("  maxRecentEvents: ${maxRecentEvents}")
    
    logInfo("=== END STATE DUMP ===")
}

/**
 * Shows all event keys that have been received from the appliance
 * Helps identify what keys a specific appliance model sends
 */
def getDiscoveredKeys() {
    logInfo("=== DISCOVERED EVENT KEYS ===")
    logInfo("Total unique keys: ${state.discoveredKeys?.size() ?: 0}")
    logInfo("")
    
    state.discoveredKeys?.sort()?.each { key, info ->
        logInfo("  ${key}")
        logInfo("    Last value: ${info.lastValue}")
        logInfo("    Count: ${info.count}")
        logInfo("    First seen: ${info.firstSeen}")
        logInfo("    Last seen: ${info.lastSeen}")
        logInfo("")
    }
    
    logInfo("=== END DISCOVERED KEYS ===")
    
    // Also update the count attribute
    sendEvent(name: "discoveredKeysCount", value: state.discoveredKeys?.size() ?: 0)
}

/**
 * Clears the discovered keys list
 */
def clearDiscoveredKeys() {
    logInfo("Clearing discovered keys")
    state.discoveredKeys = [:]
    sendEvent(name: "discoveredKeysCount", value: 0)
}

/**
 * Shows recent events for troubleshooting
 */
def getRecentEvents(BigDecimal count = 10) {
    Integer num = count?.toInteger() ?: 10
    logInfo("=== RECENT EVENTS (last ${num}) ===")
    
    def events = state.recentEvents ?: []
    def toShow = events.take(num)
    
    toShow.eachWithIndex { evt, idx ->
        logInfo("${idx + 1}. [${evt.time}] ${evt.key} = ${evt.value}")
    }
    
    if (events.size() > num) {
        logInfo("... and ${events.size() - num} more events stored")
    }
    
    logInfo("=== END RECENT EVENTS ===")
}

/**
 * Records an event for debugging purposes
 */
private void recordEvent(Map evt) {
    if (!evt?.key) return
    
    def timestamp = new Date().format("yyyy-MM-dd HH:mm:ss")
    
    // Track discovered keys
    if (state.discoveredKeys == null) state.discoveredKeys = [:]
    
    if (state.discoveredKeys.size() < MAX_DISCOVERED_KEYS) {
        if (!state.discoveredKeys.containsKey(evt.key)) {
            state.discoveredKeys[evt.key] = [
                firstSeen: timestamp,
                lastSeen: timestamp,
                lastValue: evt.value?.toString()?.take(100),  // Truncate long values
                count: 1
            ]
        } else {
            state.discoveredKeys[evt.key].lastSeen = timestamp
            state.discoveredKeys[evt.key].lastValue = evt.value?.toString()?.take(100)
            state.discoveredKeys[evt.key].count = (state.discoveredKeys[evt.key].count ?: 0) + 1
        }
    }
    
    // Track recent events
    def maxEvents = (settings?.maxRecentEvents ?: 20) as Integer
    if (maxEvents > 0) {
        if (state.recentEvents == null) state.recentEvents = []
        
        state.recentEvents.add(0, [
            time: timestamp,
            key: evt.key,
            value: evt.value?.toString()?.take(100),
            displayvalue: evt.displayvalue?.take(50)
        ])
        
        // Trim to max size
        if (state.recentEvents.size() > maxEvents) {
            state.recentEvents = state.recentEvents.take(maxEvents)
        }
    }
}

/**
 * Records a command being sent for debugging
 */
private void recordCommand(String command, Map params = [:]) {
    def timestamp = new Date().format("yyyy-MM-dd HH:mm:ss")
    def cmdInfo = params ? "${command}: ${params}" : command
    
    sendEvent(name: "lastCommandSent", value: cmdInfo.take(200))
    sendEvent(name: "lastCommandTime", value: timestamp)
    
    logDebug("Command sent: ${cmdInfo}")
}

/* ===========================================================================================================
   USER-FACING COMMANDS
   =========================================================================================================== */

/**
 * Switch capability - turns power on
 */
def on() { 
    setPower("on") 
}

/**
 * Switch capability - turns power off
 */
def off() { 
    setPower("off") 
}

/**
 * Fetches the active program via REST API to get initial timing data
 * Called with delay when OperationState transitions to Run, since the
 * Home Connect API often doesn't send RemainingProgramTime SSE events
 * until the final minutes of a cycle.
 */
def fetchActiveProgramFromApi() {
    // Only fetch if we haven't received remaining time from SSE yet
    if (state.lastApiRemainingTime != null && (state.lastApiRemainingTime as Integer) > 0) {
        logDebug("Skipping active program fetch - already have remaining time: ${state.lastApiRemainingTime}s")
        return
    }
    logInfo("Fetching active program to get initial remaining time")
    parent?.fetchActiveProgram(device)
}

/**
 * Fetches available programs from the dishwasher
 * Results are returned via z_parseAvailablePrograms callback
 */
def getAvailablePrograms() {
    logInfo("Fetching available programs")
    recordCommand("getAvailablePrograms")
    parent?.getAvailableProgramList(device)
}

/**
 * Starts the last used program (or Normal/Eco50 if none)
 * Convenience command for simple automation
 */
def start() {
    def program = getDefaultProgram()
    logInfo("Starting default program: ${program}")
    startProgram(program)
}

/**
 * Starts a program from the dropdown list
 * If no program specified, uses last program or default
 */
def startProgram(String program = null) {
    def selectedProgram = program ?: getDefaultProgram()
    def programKey = buildProgramKey(selectedProgram)
    
    // Remember this program for next time
    saveLastProgram(selectedProgram)
    
    logInfo("Starting program: ${selectedProgram} (${programKey})")
    recordCommand("startProgram", [program: selectedProgram, key: programKey])
    parent?.startProgram(device, programKey)
}

/**
 * Starts a program using the full Home Connect key
 */
def startProgramByKey(String programKey) {
    // Extract program name for saving
    def programName = extractEnum(programKey)
    saveLastProgram(programName)
    
    logInfo("Starting program by key: ${programKey}")
    recordCommand("startProgramByKey", [key: programKey])
    parent?.startProgram(device, programKey)
}

/**
 * Starts a program after a delay
 * If no program specified, uses last program or default
 */
def startProgramDelayed(BigDecimal delayMinutes, String program = null) {
    def selectedProgram = program ?: getDefaultProgram()
    def programKey = buildProgramKey(selectedProgram)
    Integer minutes = delayMinutes?.toInteger() ?: 0
    Integer delaySeconds = minutes * 60
    
    // Remember this program for next time
    saveLastProgram(selectedProgram)
    
    logInfo("Starting program '${selectedProgram}' with ${minutes} minute delay")
    recordCommand("startProgramDelayed", [program: selectedProgram, key: programKey, delayMinutes: minutes])
    
    def options = [[key: "BSH.Common.Option.StartInRelative", value: delaySeconds, unit: "seconds"]]
    parent?.startProgram(device, programKey, options)
}

/**
 * Stops the currently running program
 */
def stopProgram() {
    logInfo("Stopping program")
    recordCommand("stopProgram")
    parent?.stopProgram(device)
}

/**
 * Sets the dishwasher power state
 */
def setPower(String powerState) {
    boolean on = (powerState == "on")
    logInfo("Setting power: ${on ? 'ON' : 'OFF'}")
    recordCommand("setPower", [state: powerState])
    parent?.setPowerState(device, on)
}

/**
 * Sets an option on the selected program
 * Automatically converts string values to appropriate types
 */
def setProgramOption(String optionKey, String value) {
    logInfo("Setting option ${optionKey} = ${value}")
    recordCommand("setProgramOption", [key: optionKey, value: value])
    
    // Convert to appropriate type
    def typedValue = value
    if (value.isInteger()) {
        typedValue = value.toInteger()
    } else if (value.equalsIgnoreCase("true") || value.equalsIgnoreCase("false")) {
        typedValue = value.toBoolean()
    }
    
    parent?.setSelectedProgramOption(device, optionKey, typedValue)
}

/**
 * Builds a full program key from a short name
 */
private String buildProgramKey(String program) {
    // If already a full key, return as-is
    if (program.contains(".")) {
        return program
    }
    
    // Check if we have a mapping from getAvailablePrograms
    if (state.programMap?.containsKey(program)) {
        return state.programMap[program]
    }
    
    // Build standard Dishwasher program key
    return "Dishcare.Dishwasher.Program.${program}"
}

/**
 * Gets the default program to use when none specified
 * Returns: last program, or active program, or "Auto", or first available program
 */
private String getDefaultProgram() {
    // First choice: last used program (saved when user manually starts a program)
    def lastProgram = device.currentValue("lastProgram")
    if (lastProgram) {
        logDebug("Using last program: ${lastProgram}")
        return lastProgram
    }

    // Second choice: currently active program (if one is running)
    def activeProgram = device.currentValue("activeProgram")
    if (activeProgram && activeProgram != "None") {
        logDebug("Using active program: ${activeProgram}")
        return activeProgram
    }

    // Third choice: "Auto" is generally the best default for dishwashers
    if (state.programNames?.contains("Auto")) {
        logDebug("Using default: Auto")
        return "Auto"
    }

    // Fourth choice: "Normal" if available
    if (state.programNames?.contains("Normal")) {
        logDebug("Using default: Normal")
        return "Normal"
    }

    // Fifth choice: first available program
    if (state.programNames?.size() > 0) {
        def first = state.programNames[0]
        logDebug("Using first available: ${first}")
        return first
    }

    // Fallback: generic "Auto" and hope for the best
    logDebug("No programs known, falling back to Auto")
    return "Auto"
}

/**
 * Saves the program as the last used for future defaults
 */
private void saveLastProgram(String program) {
    if (program && program != "-- Or use startProgramByKey --") {
        sendEvent(name: "lastProgram", value: program)
        logDebug("Saved last program: ${program}")
    }
}

/**
 * Safely parses JSON with error handling
 * @param json JSON string to parse
 * @param defaultValue Value to return on parse failure (default: null)
 * @return Parsed object or defaultValue on error
 */
private def safeJsonParse(String json, def defaultValue = null) {
    try {
        return new JsonSlurper().parseText(json)
    } catch (Exception e) {
        logError("JSON parse error: ${e.message}")
        logDebug("Failed JSON: ${json?.take(200)}")
        return defaultValue
    }
}

/**
 * Safely converts a value to Integer with validation
 * @param value Value to convert
 * @param defaultValue Value to return on conversion failure (default: 0)
 * @return Integer value or defaultValue on error
 */
private Integer safeToInteger(def value, Integer defaultValue = 0) {
    if (value == null) return defaultValue

    try {
        if (value instanceof Number) {
            return value.intValue()
        }
        if (value instanceof String) {
            return value.isInteger() ? value.toInteger() : defaultValue
        }
        if (value instanceof Boolean) {
            return value ? 1 : 0
        }
        return defaultValue
    } catch (Exception e) {
        logWarn("Type conversion error for value '${value}': ${e.message}")
        return defaultValue
    }
}

/* ===========================================================================================================
   INTERNAL COMMANDS (z_ prefix)
   Called by parent app to pass data to the driver
   =========================================================================================================== */

/**
 * Parses status data from Home Connect API
 */
def z_parseStatus(String json) {
    logDebug("Parsing status")
    logTrace("Status JSON: ${json}")
    def list = safeJsonParse(json, [])
    if (list) {
        parseItemList(list)
        // Defer JSON state update to ensure all sendEvent() calls have persisted
        runIn(1, "deferredJsonStateUpdate")
    }
}

/**
 * Parses settings data from Home Connect API
 */
def z_parseSettings(String json) {
    logDebug("Parsing settings")
    logTrace("Settings JSON: ${json}")
    def list = safeJsonParse(json, [])
    if (list) {
        parseItemList(list)
        // Defer JSON state update to ensure all sendEvent() calls have persisted
        runIn(1, "deferredJsonStateUpdate")
    }
}

/**
 * Parses available programs list
 */
def z_parseAvailablePrograms(String json) {
    logDebug("Parsing available programs")
    logTrace("Programs JSON: ${json}")
    def list = safeJsonParse(json, [])

    if (!list) return

    def programMap = [:]
    def programNames = []

    list.each { prog ->
        def key = prog.key
        def name = prog.name ?: extractEnum(key)
        programMap[name] = key
        programNames << name
        logDebug("Program: ${name} -> ${key}")
    }

    state.programMap = programMap
    state.programNames = programNames

    logInfo("Found ${programNames.size()} available programs: ${programNames.join(', ')}")
    logInfo("Use 'startProgramByKey' with these keys if dropdown doesn't match your appliance")

    // Log the full mapping at debug level
    programMap.each { name, key ->
        logDebug("  ${name}: ${key}")
    }

    sendEvent(name: "availableProgramsList", value: programNames.join(", "))
}

/**
 * Parses available options for a program
 */
def z_parseAvailableOptions(String json) {
    logDebug("Parsing available options")
    logTrace("Options JSON: ${json}")
    def list = safeJsonParse(json, [])
    if (list) {
        def names = list.collect { it.name ?: extractEnum(it.key) }
        sendEvent(name: "availableOptionsList", value: names.join(", "))
    }
}

/**
 * Parses active program data including options and timing
 */
def z_parseActiveProgram(String json) {
    logDebug("Parsing active program")
    logTrace("Active program JSON: ${json}")
    def obj = safeJsonParse(json, [:])

    if (!obj) return

    // Extract program name
    def name = obj?.name ?: obj?.data?.name ?: extractEnum(obj?.key ?: obj?.data?.key)
    if (name) {
        sendEvent(name: "activeProgram", value: name)
    }

    // Parse options
    def options = obj?.options ?: obj?.data?.options
    if (options instanceof List) {
        parseItemList(options)
    }

    updateDerivedState()
    // Defer JSON state update to ensure all sendEvent() calls have persisted
    runIn(1, "deferredJsonStateUpdate")
}

/**
 * Updates event stream status (CONNECTED/DISCONNECTED)
 */
def z_updateEventStreamStatus(String status) {
    logDebug("Event stream status: ${status}")
    sendEvent(name: "eventStreamStatus", value: status)
}

/**
 * Updates event present state (legacy compatibility)
 */
def z_updateEventPresentState(String eventState) {
    sendEvent(name: "eventPresentState", value: eventState)
}

/**
 * Internal logging command - can be called from parent if needed
 */
def z_deviceLog(String level, String msg) {
    switch (level) {
        case "debug": logDebug(msg); break
        case "info": logInfo(msg); break
        case "warn": logWarn(msg); break
        case "error": logError(msg); break
        default: log.info "${device.displayName}: ${msg}"
    }
}

/* ===========================================================================================================
   EVENT PARSING
   =========================================================================================================== */

/**
 * Converts a list of status/settings items to parseEvent calls
 */
private void parseItemList(List items) {
    items?.each { item ->
        parseEvent([
            haId: device.deviceNetworkId.replace("HC3-", ""),
            key: item.key,
            value: item.value,
            displayvalue: item.displayvalue ?: item.value?.toString(),
            unit: item.unit
        ])
    }
}

/**
 * Main event handler - processes incoming events from Home Connect
 * Called by parent app when SSE events are received
 *
 * @param evt Map containing: haId, key, value, displayvalue, unit, eventType
 */
def parseEvent(Map evt) {
    checkDriverVersion()
    if (!evt?.key) return

    // Log raw event if enabled
    if (settings?.logRawEvents) {
        log.debug "${device.displayName}: RAW EVENT: ${evt}"
    }
    
    // Record event for debugging
    recordEvent(evt)
    
    logDebug("Event: ${evt.key} = ${evt.value}")
    logTrace("Event details: key=${evt.key}, value=${evt.value}, displayvalue=${evt.displayvalue}, unit=${evt.unit}")

    switch (evt.key) {

        // ===== Operation State =====
        case "BSH.Common.Status.OperationState":
            // Only a real state change restarts throttling (Run can be re-sent mid-cycle)
            if (extractEnum(evt.value) != device.currentValue("operationState")) resetPublishThrottle()
            def opState = extractEnum(evt.value)
            def previousState = device.currentValue("operationState")
            sendEvent(name: "operationState", value: opState)
            
            // Push button 1 when cycle completes (transition to Finished)
            if (opState == "Finished" && previousState == "Run") {
                logInfo("Cycle complete - pushing button 1")
                sendEvent(name: "pushed", value: 1, isStateChange: true, descriptionText: "Cycle complete")
            }
            
            // Push button 4 on error
            if (opState == "Error") {
                logWarn("Error state detected - pushing button 4")
                sendEvent(name: "pushed", value: 4, isStateChange: true, descriptionText: "Error detected")
                sendAlert("Error", "Dishwasher reported an error")
            }
            
            // Track program start time for elapsed time calculation
            if (opState == "Run" && previousState != "Run") {
                state.programStartTime = now()
                state.receivedElapsedTime = false
                state.lastApiRemainingTime = null
                state.lastApiRemainingTimeAt = null
                state.estimatedEndTimeMs = null
                logDebug("Program started - tracking start time for elapsed calculation")
                // Start local timer ticker to keep display current between API events
                startTimerTicker()
                // Fetch active program to get initial remaining time
                // (API often doesn't send RemainingProgramTime SSE events until final minutes)
                runIn(5, "fetchActiveProgramFromApi")
            }

            // Seed programStartTime for already-running cycles (e.g. after driver update/initialize)
            if (opState == "Run" && !state.programStartTime) {
                Integer remainingSec = device.currentValue("remainingProgramTime") as Integer
                Integer progress    = device.currentValue("programProgress") as Integer
                if (progress != null && progress > 0 && remainingSec != null && remainingSec > 0) {
                    // Estimate total duration from progress + remaining, then back-calculate start
                    Long estTotalSec  = Math.round(remainingSec / ((100 - progress) / 100.0))
                    Long estElapsedMs = (estTotalSec - remainingSec) * 1000L
                    state.programStartTime = now() - estElapsedMs
                    logInfo("Seeded programStartTime from progress (${progress}%) and remaining (${remainingSec}s)")
                } else {
                    // No progress/remaining data yet — just start from now
                    state.programStartTime = now()
                    logInfo("Seeded programStartTime to now() (no progress data available)")
                }
                state.receivedElapsedTime = false
                startTimerTicker()
            }

            // Handle program end states
            if (opState == "Finished") {
                stopTimerTicker()
                finalizeProgramState()
            } else if (opState in ["Ready", "Inactive"]) {
                stopTimerTicker()
                resetProgramState()
            }
            runIn(1, "deferredJsonStateUpdate")
            break

        // ===== Door State =====
        case "BSH.Common.Status.DoorState":
            def doorState = extractEnum(evt.value)
            sendEvent(name: "doorState", value: doorState)
            sendEvent(name: "contact", value: (doorState == "Open" ? "open" : "closed"))
            runIn(1, "deferredJsonStateUpdate")
            break

        // ===== Interior Light =====
        case "BSH.Common.Status.InteriorIlluminationActive":
            def lightState = evt.value ? "on" : "off"
            sendEvent(name: "interiorLight", value: lightState, descriptionText: "Interior light is ${lightState}")
            runIn(1, "deferredJsonStateUpdate")
            break

        // ===== Remote/Local Control =====
        case "BSH.Common.Status.RemoteControlStartAllowed":
            sendEvent(name: "remoteControlStartAllowed", value: evt.value.toString())
            runIn(1, "deferredJsonStateUpdate")
            break

        case "BSH.Common.Status.RemoteControlActive":
            sendEvent(name: "remoteControlActive", value: evt.value.toString())
            runIn(1, "deferredJsonStateUpdate")
            break

        case "BSH.Common.Status.LocalControlActive":
            sendEvent(name: "localControlActive", value: evt.value.toString())
            break

        // ===== Power State =====
        case "BSH.Common.Setting.PowerState":
            def power = extractEnum(evt.value)
            sendEvent(name: "powerState", value: power)
            sendEvent(name: "switch", value: (power == "On" ? "on" : "off"))
            runIn(1, "deferredJsonStateUpdate")
            break

        // ===== Timing =====
        case "BSH.Common.Option.RemainingProgramTime":
            Integer sec = safeToInteger(evt.value)
            logDebug("RemainingProgramTime received: ${sec}s (current attr: ${device.currentValue('remainingProgramTime')})")
            if (shouldUpdateTiming(sec)) {
                if (publishTiming("remaining", sec)) {
                    sendEvent(name: "remainingProgramTime", value: sec)
                    sendEvent(name: "remainingProgramTimeFormatted", value: formatRemainingTime(sec))
                }
                logDebug("RemainingProgramTime updated to ${sec}s (${formatRemainingTime(sec)})")
                // Track API-reported remaining time for local countdown
                state.lastApiRemainingTime = sec
                state.lastApiRemainingTimeAt = now()
                // Store estimated end time in millis for deriving remaining time
                if (sec > 0) {
                    state.estimatedEndTimeMs = now() + (sec * 1000L)
                }
                // Reset ticker phase so next tick is a full 60s from this fresh data
                if (device.currentValue("operationState") == "Run") {
                    startTimerTicker()
                }
                runIn(1, "deferredJsonStateUpdate")
            }
            break

        case "BSH.Common.Option.ElapsedProgramTime":
            Integer sec = safeToInteger(evt.value)
            state.receivedElapsedTime = true
            if (publishTiming("elapsed", sec)) {
                sendEvent(name: "elapsedProgramTime", value: sec)
                sendEvent(name: "elapsedProgramTimeFormatted", value: secondsToTime(sec))
            }
            // Reset ticker phase — API is providing elapsed, so next tick
            // only needs to countdown remaining from its last anchor
            if (device.currentValue("operationState") == "Run") {
                startTimerTicker()
            }
            runIn(1, "deferredJsonStateUpdate")
            break

        case "BSH.Common.Option.ProgramProgress":
            Integer progress = safeToInteger(evt.value)
            if (publishProgress(progress)) {
                sendEvent(name: "programProgress", value: progress)
                sendEvent(name: "progressBar", value: "${progress}%")
                runIn(1, "deferredJsonStateUpdate")
            }
            break

        case "BSH.Common.Option.StartInRelative":
            Integer sec = safeToInteger(evt.value)
            sendEvent(name: "startInRelative", value: secondsToTime(sec))
            break

        case "BSH.Common.Option.RemainingProgramTimeIsEstimated":
            def isEstimated = evt.value?.toString()?.toLowerCase() == "true"
            sendEvent(name: "remainingProgramTimeIsEstimated", value: isEstimated.toString())
            // Re-format remaining time with/without "~" prefix
            Integer currentRemaining = device.currentValue("remainingProgramTime") as Integer
            if (currentRemaining != null && currentRemaining > 0) {
                String formatted = secondsToTime(currentRemaining)
                sendEvent(name: "remainingProgramTimeFormatted", value: isEstimated ? "~${formatted}" : formatted)
            }
            break

        // ===== Forecasts =====
        case "BSH.Common.Option.WaterForecast":
            sendEvent(name: "waterForecast", value: safeToInteger(evt.value))
            runIn(1, "deferredJsonStateUpdate")
            break

        case "BSH.Common.Option.EnergyForecast":
            sendEvent(name: "energyForecast", value: safeToInteger(evt.value))
            runIn(1, "deferredJsonStateUpdate")
            break

        // ===== Programs =====
        case "BSH.Common.Root.ActiveProgram":
            sendEvent(name: "activeProgram", value: evt.displayvalue ?: extractEnum(evt.value))
            runIn(1, "deferredJsonStateUpdate")
            break

        case "BSH.Common.Root.SelectedProgram":
            sendEvent(name: "selectedProgram", value: evt.displayvalue ?: extractEnum(evt.value))
            runIn(1, "deferredJsonStateUpdate")
            break

        // ===== Dishwasher-Specific Options =====
        // Handles all Dishcare.Dishwasher.Option.* keys dynamically
        case ~/Dishcare\.Dishwasher\.Option\..*/:
            def attr = evt.key.split("\\.").last()
            sendEvent(name: attr, value: evt.value.toString())
            logDebug("Dishwasher option: ${attr} = ${evt.value}")
            break

        // ===== Dishwasher Events =====
        case "Dishcare.Dishwasher.Event.RinseAidNearlyEmpty":
            def value = extractEnum(evt.value)
            sendEvent(name: "RinseAidNearlyEmpty", value: value)
            if (value == "Present") {
                logInfo("Rinse aid low - pushing button 3")
                sendEvent(name: "pushed", value: 3, isStateChange: true, descriptionText: "Rinse aid low")
                sendAlert("RinseAidLow", "Rinse aid is nearly empty")
            }
            runIn(1, "deferredJsonStateUpdate")
            break

        case "Dishcare.Dishwasher.Event.SaltNearlyEmpty":
            def value = extractEnum(evt.value)
            sendEvent(name: "SaltNearlyEmpty", value: value)
            if (value == "Present") {
                logInfo("Salt low - pushing button 2")
                sendEvent(name: "pushed", value: 2, isStateChange: true, descriptionText: "Salt low")
                sendAlert("SaltLow", "Salt is nearly empty")
            }
            runIn(1, "deferredJsonStateUpdate")
            break

        // Lack events fire when the reservoir is fully empty and repeat every few
        // minutes while it stays empty, so only push the button on the transition
        case "Dishcare.Dishwasher.Event.RinseAidLack":
            def value = extractEnum(evt.value)
            def wasPresent = device.currentValue("RinseAidLack") == "Present"
            sendEvent(name: "RinseAidLack", value: value)
            if (value == "Present" && !wasPresent) {
                logInfo("Rinse aid empty - pushing button 3")
                sendEvent(name: "pushed", value: 3, isStateChange: true, descriptionText: "Rinse aid empty")
                sendAlert("RinseAidEmpty", "Rinse aid is empty")
            }
            runIn(1, "deferredJsonStateUpdate")
            break

        case "Dishcare.Dishwasher.Event.SaltLack":
            def value = extractEnum(evt.value)
            def wasPresent = device.currentValue("SaltLack") == "Present"
            sendEvent(name: "SaltLack", value: value)
            if (value == "Present" && !wasPresent) {
                logInfo("Salt empty - pushing button 2")
                sendEvent(name: "pushed", value: 2, isStateChange: true, descriptionText: "Salt empty")
                sendAlert("SaltEmpty", "Salt is empty")
            }
            runIn(1, "deferredJsonStateUpdate")
            break

        // ===== Program Finished Event =====
        case "BSH.Common.Event.ProgramFinished":
            def value = extractEnum(evt.value)
            logDebug("Program finished event: ${value}")
            // Note: Cycle complete button push is handled by OperationState transition
            // This event just confirms the program has finished
            break

        // ===== Program Aborted Event =====
        case "BSH.Common.Event.ProgramAborted":
            def value = extractEnum(evt.value)
            logDebug("Program aborted event: ${value}")
            if (value == "Present") {
                logInfo("Program was aborted")
                sendAlert("ProgramAborted", "Dishwasher program was aborted")
            }
            break

        // ===== Ambient Light (Emotion Light) - Siemens =====
        case "BSH.Common.Setting.AmbientLightEnabled":
            sendEvent(name: "ambientLightEnabled", value: evt.value.toString())
            break

        case "BSH.Common.Setting.AmbientLightBrightness":
            sendEvent(name: "ambientLightBrightness", value: safeToInteger(evt.value))
            break

        case "BSH.Common.Setting.AmbientLightColor":
            // Use displayvalue (e.g., "white") if available, otherwise extract enum
            sendEvent(name: "ambientLightColor", value: evt.displayvalue ?: extractEnum(evt.value))
            break

        // ===== Unhandled =====
        default:
            logDebug("Unhandled event: ${evt.key} = ${evt.value}")
            
            // Store unhandled event for troubleshooting
            def timestamp = new Date().format("yyyy-MM-dd HH:mm:ss")
            sendEvent(name: "lastUnhandledEvent", value: "${evt.key}=${evt.value}".take(200))
            sendEvent(name: "lastUnhandledEventTime", value: timestamp)
            
            // Log at info level if it looks like a significant event
            if (evt.key?.contains("Event.") || evt.key?.contains("Status.")) {
                // Report each unhandled key once at info level; repeats go to debug
                def reported = state.unhandledReported ?: []
                if (!reported.contains(evt.key)) {
                    logInfo("UNHANDLED SIGNIFICANT EVENT: ${evt.key} = ${evt.value} - Please report this to the developer")
                    if (reported.size() < 50) state.unhandledReported = reported + [evt.key]
                } else {
                    logDebug("Unhandled event (already reported): ${evt.key} = ${evt.value}")
                }
            }
    }
}

/* ===========================================================================================================
   TIMING HELPERS
   =========================================================================================================== */

/**
 * Calculates remaining time using the best available data source:
 * 1. Estimated end time (most accurate when set from API data)
 * 2. Last API-reported remaining time with elapsed countdown
 * 3. Estimation from elapsed time and progress percentage
 * Returns null if no calculation is possible.
 */
private Integer calculateRemainingTime() {
    // Method 1: Derive from stored estimated end time (set when API reports remaining time)
    if (state.estimatedEndTimeMs != null) {
        Integer remaining = Math.max(0, ((state.estimatedEndTimeMs as Long) - now()) / 1000 as Integer)
        return remaining
    }

    // Method 2: Count down from last API-reported value
    if (state.lastApiRemainingTime != null && state.lastApiRemainingTimeAt != null) {
        Integer secSinceUpdate = ((now() - state.lastApiRemainingTimeAt) / 1000).toInteger()
        return Math.max(0, (state.lastApiRemainingTime as Integer) - secSinceUpdate)
    }

    // Method 3: Estimate from elapsed time and progress percentage
    if (state.programStartTime) {
        Integer progress = device.currentValue("programProgress") as Integer
        if (progress != null && progress > 5) {  // Need at least 5% for reasonable estimate
            Integer elapsedSec = ((now() - state.programStartTime) / 1000).toInteger()
            Integer estimatedRemaining = (elapsedSec * ((100 - progress) / (double) progress)).toInteger()
            logDebug("Estimated remaining time from progress: ${estimatedRemaining}s (${progress}% done, ${elapsedSec}s elapsed)")
            return Math.max(0, estimatedRemaining)
        }
    }

    return null
}

/**
 * Determines if a timing update should be applied
 * Filters spurious zero values that sometimes occur during active runs
 */
private boolean shouldUpdateTiming(Integer newValue) {
    if (newValue == 0) {
        def opState = device.currentValue("operationState")
        if (opState == "Run") {
            def currentRemaining = device.currentValue("remainingProgramTime") as Integer
            if (currentRemaining && currentRemaining > 60) {
                logDebug("Ignoring spurious zero remainingProgramTime during Run")
                return false
            }
        }
    }
    return true
}

/**
 * Resets all program-related state when a cycle ends
 */
/**
 * Finalizes program state when cycle completes (OperationState = Finished).
 * Preserves final elapsed time and sets progress to 100%, so dashboards
 * show the completed state rather than zeroing everything out.
 */
private void finalizeProgramState() {
    logDebug("Finalizing program state (cycle complete)")

    // Calculate and preserve final elapsed time
    if (state.programStartTime) {
        Integer elapsedSec = ((now() - state.programStartTime) / 1000).toInteger()
        sendEvent(name: "elapsedProgramTime", value: elapsedSec)
        sendEvent(name: "elapsedProgramTimeFormatted", value: secondsToTime(elapsedSec))
        logInfo("Cycle completed in ${secondsToTime(elapsedSec)}")
    }

    // Set final values immediately (not deferred)
    sendEvent(name: "remainingProgramTime", value: 0)
    sendEvent(name: "remainingProgramTimeFormatted", value: "00:00")
    sendEvent(name: "remainingProgramTimeIsEstimated", value: "false")
    sendEvent(name: "programProgress", value: 100)
    sendEvent(name: "progressBar", value: "100%")
    sendEvent(name: "estimatedEndTimeFormatted", value: "")
    sendEvent(name: "cyclePhase", value: "Complete")
    sendEvent(name: "friendlyStatus", value: "Complete")

    // Clear internal tracking state
    state.programStartTime = null
    state.receivedElapsedTime = false
    state.lastApiRemainingTime = null
    state.lastApiRemainingTimeAt = null
    state.estimatedEndTimeMs = null
}

/**
 * Resets all program-related state when appliance returns to Ready/Inactive.
 * Zeros everything to prepare for the next cycle.
 */
private void resetProgramState() {
    logDebug("Resetting program state")
    state.programStartTime = null
    state.receivedElapsedTime = false
    state.lastApiRemainingTime = null
    state.lastApiRemainingTimeAt = null
    state.estimatedEndTimeMs = null
    sendEvent(name: "remainingProgramTime", value: 0)
    sendEvent(name: "remainingProgramTimeFormatted", value: "00:00")
    sendEvent(name: "remainingProgramTimeIsEstimated", value: "false")
    sendEvent(name: "elapsedProgramTime", value: 0)
    sendEvent(name: "elapsedProgramTimeFormatted", value: "00:00")
    sendEvent(name: "programProgress", value: 0)
    sendEvent(name: "progressBar", value: "0%")
    sendEvent(name: "estimatedEndTimeFormatted", value: "")
    sendEvent(name: "cyclePhase", value: "Idle")
    sendEvent(name: "friendlyStatus", value: "Ready")
    sendEvent(name: "startInRelative", value: "")
    sendEvent(name: "activeProgram", value: "None")
}

/**
 * Starts the local timer ticker to update elapsed/remaining time every 60 seconds.
 * Keeps the device page current even when Home Connect stops sending events mid-cycle.
 */
private void startTimerTicker() {
    unschedule("tickProgramTimers")
    runIn(60, "tickProgramTimers")
    logDebug("Timer ticker started")
}

private void stopTimerTicker() {
    unschedule("tickProgramTimers")
    logDebug("Timer ticker stopped")
}

/**
 * Periodic tick (every 60s) that updates elapsed and remaining time locally.
 * Only active while operationState == Run. Real API events override these estimates.
 */
def tickProgramTimers() {
    try {
        def opState = device.currentValue("operationState") as String
        if (opState != "Run") {
            logDebug("Timer tick: not in Run state (${opState}), stopping ticker")
            return
        }

        // Update elapsed time from programStartTime
        if (state.programStartTime && !state.receivedElapsedTime) {
            Integer elapsedSec = ((now() - state.programStartTime) / 1000).toInteger()
            if (publishTiming("elapsed", elapsedSec)) {
                sendEvent(name: "elapsedProgramTime", value: elapsedSec)
                sendEvent(name: "elapsedProgramTimeFormatted", value: secondsToTime(elapsedSec))
            }
        }

        // Count down remaining time
        Integer remaining = calculateRemainingTime()
        if (remaining != null) {
            if (publishTiming("remaining", remaining)) {
                sendEvent(name: "remainingProgramTime", value: remaining)
                sendEvent(name: "remainingProgramTimeFormatted", value: formatRemainingTime(remaining))
            }
        }

        // Re-derive estimated end time, cycle phase, friendly status
        updateDerivedState()
        updateJsonState()

        // Schedule next tick
        runIn(60, "tickProgramTimers")
    } catch (Exception e) {
        logWarn("Timer tick error: ${e.message}")
        // Reschedule even on error
        runIn(60, "tickProgramTimers")
    }
}

/* ===========================================================================================================
   DERIVED STATE CALCULATIONS
   =========================================================================================================== */

/**
 * Updates derived attributes based on current state
 * - estimatedEndTimeFormatted: When the cycle should complete
 * - cyclePhase: Current phase of the wash cycle
 * - friendlyStatus: Human-readable status message
 */
private void updateDerivedState() {
    try {
        String opState = device.currentValue("operationState") as String
        Integer remainingSec = device.currentValue("remainingProgramTime") as Integer
        Integer progress = device.currentValue("programProgress") as Integer

        // Infer Run state if operationState is missing but timing values indicate active cycle
        // This handles the case where the dishwasher was already running when the stream
        // connected or after a driver update mid-cycle (no OperationState SSE event arrives)
        if (!opState && remainingSec != null && remainingSec > 0 && progress != null && progress > 0) {
            opState = "Run"
            logDebug("Inferred operationState=Run from active timing values (progress=${progress}%, remaining=${remainingSec}s)")
            sendEvent(name: "operationState", value: opState)
        }

        // Seed programStartTime if missing during Run state
        if (opState == "Run" && !state.programStartTime && remainingSec != null && remainingSec > 0 && progress != null && progress > 0) {
            Long estTotalSec = Math.round(remainingSec / ((100 - progress) / 100.0))
            Long estElapsedMs = (estTotalSec - remainingSec) * 1000L
            state.programStartTime = now() - estElapsedMs
            state.receivedElapsedTime = false
            logDebug("Seeded programStartTime from derived state (progress=${progress}%, remaining=${remainingSec}s)")
        }

        // Estimate remaining time if API hasn't provided it yet
        if (opState == "Run" && (remainingSec == null || remainingSec == 0)) {
            Integer estimated = calculateRemainingTime()
            if (estimated != null && estimated > 0) {
                remainingSec = estimated
                if (publishTiming("remaining", remainingSec)) {
                    sendEvent(name: "remainingProgramTime", value: remainingSec)
                    sendEvent(name: "remainingProgramTimeFormatted", value: formatRemainingTime(remainingSec))
                }
            }
        }

        // Calculate estimated end time
        if (remainingSec != null && remainingSec > 0 && opState == "Run") {
            Long endMillis = now() + (remainingSec * 1000L)
            // Store for future remaining time derivation
            if (state.estimatedEndTimeMs == null) {
                state.estimatedEndTimeMs = endMillis
            }
            TimeZone tz = location?.timeZone ?: TimeZone.getDefault()
            String endFormatted = new Date(endMillis).format("h:mm a", tz)
            sendEvent(name: "estimatedEndTimeFormatted", value: endFormatted)
        } else if (opState != "Run") {
            sendEvent(name: "estimatedEndTimeFormatted", value: "")
        }

        // Calculate elapsed time if appliance doesn't send it via SSE
        if (opState == "Run" && !state.receivedElapsedTime && state.programStartTime) {
            Integer elapsedSec = ((now() - state.programStartTime) / 1000).toInteger()
            if (publishTiming("elapsed", elapsedSec)) {
                sendEvent(name: "elapsedProgramTime", value: elapsedSec)
                sendEvent(name: "elapsedProgramTimeFormatted", value: secondsToTime(elapsedSec))
            }
        }

        // Determine cycle phase based on progress
        String phase = determineCyclePhase(opState, progress)
        if (phase) {
            sendEvent(name: "cyclePhase", value: phase)
        }

        // Generate friendly status message
        String friendly = determineFriendlyStatus(opState, phase, remainingSec)
        if (friendly) {
            sendEvent(name: "friendlyStatus", value: friendly)
        }

    } catch (Exception e) {
        logWarn("Error updating derived state: ${e.message}")
    }
}

/**
 * Determines the current cycle phase based on operation state and progress
 */
private String determineCyclePhase(String opState, Integer progress) {
    if (opState == "Finished") return "Complete"
    if (opState in ["Ready", "Inactive"]) return "Idle"
    if (progress == null) return null

    // Approximate phases based on typical dishwasher cycle (only when running)
    if (progress < 5) return "Prewash"
    if (progress < 40) return "Wash"
    if (progress < 70) return "Rinse"
    if (progress < 100) return "Dry"
    return "Complete"
}

/**
 * Generates a human-readable status message
 */
private String determineFriendlyStatus(String opState, String phase, Integer remainingSec) {
    switch (opState) {
        case "Ready":
        case "Inactive":
            return "Ready"
        case "DelayedStart":
            return "Waiting to start"
        case "Run":
            if (phase == "Dry") return "Drying"
            if (phase == "Rinse") return "Rinsing"
            if (remainingSec != null && remainingSec <= 600) return "Finishing soon"
            return "Running"
        case "Pause":
            return "Paused"
        case "Finished":
            return "Complete"
        case "ActionRequired":
            return "Action required"
        case "Aborting":
            return "Stopping"
        case "Error":
            return "Error"
        default:
            return opState ?: "Unknown"
    }
}

/* ===========================================================================================================
   ALERT HANDLING
   =========================================================================================================== */

/**
 * Sends an alert event and updates the lastAlert attributes
 */
private void sendAlert(String alertType, String message) {
    def timestamp = new Date().format("yyyy-MM-dd HH:mm:ss", location?.timeZone ?: TimeZone.getDefault())
    sendEvent(name: "lastAlert", value: "${alertType}: ${message}")
    sendEvent(name: "lastAlertTime", value: timestamp)
    logInfo("Alert: ${alertType} - ${message}")
}

/* ===========================================================================================================
   JSON STATE FOR NODE-RED
   =========================================================================================================== */

/**
 * Deferred JSON state update - called via runIn() after batch event processing
 * Ensures all sendEvent() calls have persisted before reading device.currentValue()
 */
def deferredJsonStateUpdate() {
    updateDerivedState()
    updateJsonState()
}

/**
 * Updates the jsonState attribute with current device state
 * This provides a single attribute containing all state for easy Node-RED integration
 */
private void updateJsonState() {
    // jsonState is opt-in (Home Connect Integration app setting) because it
    // creates a large event on every update; clear any stale value when off
    if (!parent?.isJsonStateEnabled()) {
        if (device.currentValue("jsonState") != null) device.deleteCurrentState("jsonState")
        return
    }
    try {
        def stateMap = [
            // Status
            operationState: device.currentValue("operationState"),
            doorState: device.currentValue("doorState"),
            powerState: device.currentValue("powerState"),
            friendlyStatus: device.currentValue("friendlyStatus"),
            interiorLight: device.currentValue("interiorLight"),
            
            // Program
            activeProgram: device.currentValue("activeProgram"),
            selectedProgram: device.currentValue("selectedProgram"),
            programProgress: device.currentValue("programProgress"),
            cyclePhase: device.currentValue("cyclePhase"),
            
            // Timing
            remainingProgramTime: device.currentValue("remainingProgramTime"),
            remainingProgramTimeFormatted: device.currentValue("remainingProgramTimeFormatted"),
            elapsedProgramTime: device.currentValue("elapsedProgramTime"),
            elapsedProgramTimeFormatted: device.currentValue("elapsedProgramTimeFormatted"),
            estimatedEndTime: device.currentValue("estimatedEndTimeFormatted"),
            
            // Forecasts
            waterForecast: device.currentValue("waterForecast"),
            energyForecast: device.currentValue("energyForecast"),

            // Control
            remoteControlStartAllowed: device.currentValue("remoteControlStartAllowed"),
            remoteControlActive: device.currentValue("remoteControlActive"),

            // Alerts
            saltLow: device.currentValue("SaltNearlyEmpty") == "Present" || device.currentValue("SaltLack") == "Present",
            rinseAidLow: device.currentValue("RinseAidNearlyEmpty") == "Present" || device.currentValue("RinseAidLack") == "Present",
            saltEmpty: device.currentValue("SaltLack") == "Present",
            rinseAidEmpty: device.currentValue("RinseAidLack") == "Present",
            lastAlert: device.currentValue("lastAlert"),
        ]
        
        def json = new groovy.json.JsonOutput().toJson(stateMap)
        sendEvent(name: "jsonState", value: json)
        
    } catch (Exception e) {
        logWarn("Error updating JSON state: ${e.message}")
    }
}

/* ===========================================================================================================
   UTILITY METHODS
   =========================================================================================================== */

/**
 * Extracts the last segment from a dotted enum value
 * e.g., "BSH.Common.EnumType.PowerState.On" → "On"
 */
private String extractEnum(String full) {
    if (!full) return null
    return full.substring(full.lastIndexOf(".") + 1)
}

/**
 * Converts seconds to HH:MM format
 */
private String secondsToTime(Integer sec) {
    if (sec == null || sec <= 0) return "00:00"
    long hours = sec / 3600
    long minutes = (sec % 3600) / 60
    return String.format("%02d:%02d", hours, minutes)
}

/**
 * Formats remaining time with "~" prefix when the appliance reports it as estimated
 */
private String formatRemainingTime(Integer sec) {
    String time = secondsToTime(sec)
    boolean isEstimated = device.currentValue("remainingProgramTimeIsEstimated") == "true"
    return (isEstimated && sec > 0) ? "~${time}" : time
}

/* ===========================================================================================================
   LOGGING METHODS
   =========================================================================================================== */

private void logTrace(String msg) {
    if (settings?.traceLogging) {
        log.trace "${device.displayName}: ${msg}"
    }
}

/* ===========================================================================================================
   EVENT THROTTLING ("Progress update step" / "Remaining/elapsed time update interval" preferences)
   =========================================================================================================== */

/**
 * Whether a programProgress value should be published under the progressStep
 * preference. 0%, 100%, the first value and a drop (new cycle) always go through.
 */
private boolean publishProgress(Integer progress) {
    Integer step = (settings?.progressStep ?: "1").toString().toInteger()
    if (step <= 1 || progress == null) return true
    Integer last = state.lastPublishedProgress as Integer
    if (last == null || progress <= 0 || progress >= 100 || progress < last || progress - last >= step) {
        state.lastPublishedProgress = progress
        return true
    }
    return false
}

/**
 * Whether a remaining/elapsed time value should be published under the
 * timingInterval preference. Zero and the first value always go through.
 */
private boolean publishTiming(String group, Integer sec) {
    Integer mins = (settings?.timingInterval ?: "0").toString().toInteger()
    if (mins <= 0 || sec == null) return true
    String key = "lastPublished_${group}"
    Long last = state[key] as Long
    if (last == null || sec <= 0 || now() - last >= mins * 60000L) {
        state[key] = now()
        return true
    }
    return false
}

/**
 * Clears throttle history so the next values publish immediately
 * (called on operation state changes and initialize)
 */
private void resetPublishThrottle() {
    state.remove("lastPublishedProgress")
    state.remove("lastPublished_remaining")
    state.remove("lastPublished_elapsed")
}

private void logDebug(String msg) {
    if (settings?.debugLogging || settings?.traceLogging) {
        log.debug "${device.displayName}: ${msg}"
    }
}

private void logInfo(String msg) {
    if (settings?.txtEnable != false) {
        log.info "${device.displayName}: ${msg}"
    }
}

private void logWarn(String msg) {
    log.warn "${device.displayName}: ${msg}"
}

private void logError(String msg) {
    log.error "${device.displayName}: ${msg}"
}
