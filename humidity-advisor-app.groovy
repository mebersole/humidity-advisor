definition(
    name: "Humidity Window Advisor",
    namespace: "mark.home",
    author: "Mark Ebersole",
    description: "Updates a virtual humidity advisor device using selected indoor/outdoor temp and humidity sensors.",
    category: "Convenience",
    iconUrl: "",
    iconX2Url: ""
)

preferences {
    section("Advisor Zone") {
        input "zoneName", "text", title: "Name for this advisor zone", defaultValue: "Humidity Advisor", required: true
    }
    
    section("Indoor Sensors") {
    	input "indoorSensors", "capability.relativeHumidityMeasurement", title: "Indoor temperature/humidity sensors", multiple: true, required: true
	}

	section("Outdoor Sensors") {
    	input "outdoorSensors", "capability.relativeHumidityMeasurement", title: "Outdoor temperature/humidity sensors", multiple: true, required: true
	}

    section("Notifications - optional") {
        input "notifier", "capability.notification", title: "Notification device", multiple: true, required: false
    }

    section("Thresholds") {
        input "targetIndoorRH", "number", title: "Target indoor RH %", defaultValue: 60, required: true
        input "highIndoorRH", "number", title: "High indoor RH warning %", defaultValue: 70, required: true
        input "dryingMargin", "number", title: "Outdoor air must be this much drier, g/m³", defaultValue: 1.0, required: true
        input "comfortTempAdvantage", "number", title: "Outdoor air must be this many °F cooler for comfort opening", defaultValue: 4.0, required: true
        input "notifyOnlyOnChange", "bool", title: "Only notify when recommendation changes?", defaultValue: true
    }

    section("Logging") {
        input "enableDebugLogging", "bool", title: "Enable debug logging?", defaultValue: false, required: true
    }
}

def getAppLabel() {
    return "Humidity Advisor - ${zoneName ?: 'Unnamed Zone'}"
}

def installed() {
    app.updateLabel(getAppLabel())
    initialize()
}

def updated() {
    app.updateLabel(getAppLabel())
    initialize()
}

def initialize() {
    createChildIfNeeded()
    runIn(3, "evaluateNow")
}

def createChildIfNeeded() {
    String dni = getChildDni()
    String labelName = "Humidity Advisor - ${zoneName}" ?: "Humidity Advisor"

    if (!getChildDevice(dni)) {
        addChildDevice(
            "mark.home",
            "Humidity Advisor Device",
            dni,
            [
                name: labelName,
                label: labelName,
                isComponent: false
            ]
        )
    } else {
        getChildDevice(dni)?.setLabel(labelName)
    }
}

String getChildDni() {
    return "humidity-advisor-device-${app.id}"
}

def evaluateNow() {
    Double indoorTemp = avgDeviceValue(indoorSensors, "temperature")
    Double indoorRH = avgDeviceValue(indoorSensors, "humidity")
    Double outdoorTemp = avgDeviceValue(outdoorSensors, "temperature")
    Double outdoorRH = avgDeviceValue(outdoorSensors, "humidity")

    debugLog "Indoor temp avg: ${indoorTemp}"
    debugLog "Indoor RH avg: ${indoorRH}"
    debugLog "Outdoor temp avg: ${outdoorTemp}"
    debugLog "Outdoor RH avg: ${outdoorRH}"

    if ([indoorTemp, indoorRH, outdoorTemp, outdoorRH].any { it == null }) {
        log.warn "Missing required sensor data."
        return
    }

    Map indoor = calcAir(indoorTemp, indoorRH)
    Map outdoor = calcAir(outdoorTemp, outdoorRH)

    Double dryingScore = indoor.absoluteHumidity - outdoor.absoluteHumidity
    Double comfortScore = indoorTemp - outdoorTemp

    String windowRec
    String dehuRec
    String overall
    String reason

    if (dryingScore >= dryingMargin) {
        windowRec = "Open windows"
        dehuRec = "Dehumidifier can rest"
        overall = "Open windows"
        reason = "Outdoor air is meaningfully drier than indoor air."
    }
    else if (comfortScore >= comfortTempAdvantage && dryingScore >= -0.75) {
        windowRec = "Open windows for comfort"
        dehuRec = "Monitor humidity"
        overall = "Open windows for comfort, but monitor humidity"
        reason = "Outdoor air is much cooler, and the moisture penalty is small."
    }
    else if (indoorRH >= targetIndoorRH) {
        windowRec = "Close windows"
        dehuRec = "Run dehumidifier"
        overall = "Close windows and run dehumidifier"
        reason = "Indoor humidity is above target, and outdoor air is not dry enough to help."
    }
    else {
        windowRec = "No strong window change"
        dehuRec = "Dehumidifier optional"
        overall = "Hold current state"
        reason = "Indoor humidity is acceptable, and outdoor air is not clearly better."
    }

    if (indoorRH >= highIndoorRH && outdoor.absoluteHumidity >= indoor.absoluteHumidity) {
        windowRec = "Close windows"
        dehuRec = "Run dehumidifier"
        overall = "Close windows and run dehumidifier"
        reason = "Indoor RH is high, and outdoor air would add moisture."
    }
    
    overall = "${getAppLabel()}: ${overall}"

    Map data = [
        windowRecommendation: windowRec,
        dehumidifierRecommendation: dehuRec,
        overallRecommendation: overall,
        reason: reason,

        indoorDewPoint: round1(indoor.dewPointF),
        outdoorDewPoint: round1(outdoor.dewPointF),
        indoorAbsoluteHumidity: round1(indoor.absoluteHumidity),
        outdoorAbsoluteHumidity: round1(outdoor.absoluteHumidity),
        dryingScore: round1(dryingScore),
        comfortScore: round1(comfortScore)
    ]

    getChildDevice(getChildDni())?.updateAdvisor(data)

    maybeNotify(overall, reason, indoorTemp, indoorRH, outdoorTemp, outdoorRH, indoor, outdoor, dryingScore, comfortScore)
}

Double avgDeviceValue(devices, String attrName) {
    if (!devices) return null

    List<Double> values = []

    devices.each { dev ->
        def raw = dev.currentValue(attrName)

        if (raw != null) {
            try {
                values << (raw as Double)
            } catch (e) {
                log.warn "Could not read ${attrName} from ${dev.displayName}: ${raw}"
            }
        }
    }

    if (!values) return null

    return values.sum() / values.size()
}

Map calcAir(Double tempF, Double rh) {
    Double tempC = (tempF - 32.0) * 5.0 / 9.0

    Double a = 17.625
    Double b = 243.04

    Double gamma = Math.log(rh / 100.0) + ((a * tempC) / (b + tempC))
    Double dewPointC = (b * gamma) / (a - gamma)
    Double dewPointF = dewPointC * 9.0 / 5.0 + 32.0

    Double svp = 6.112 * Math.exp((17.67 * tempC) / (tempC + 243.5))
    Double avp = svp * rh / 100.0
    Double absoluteHumidity = 216.7 * avp / (tempC + 273.15)

    return [
        dewPointF: dewPointF,
        absoluteHumidity: absoluteHumidity
    ]
}

void maybeNotify(String overall, String reason, Double indoorTemp, Double indoorRH, Double outdoorTemp, Double outdoorRH, Map indoor, Map outdoor, Double dryingScore, Double comfortScore) {
    if (!notifier) return

    if (notifyOnlyOnChange && state.lastOverall == overall) {
        debugLog("Not notifying")
        return
    }

    String msg =
        "${overall}\n\n" +
        "Indoor avg: ${round1(indoorTemp)}°F / ${round1(indoorRH)}% RH / DP ${round1(indoor.dewPointF)}°F / AH ${round1(indoor.absoluteHumidity)} g/m³\n" +
        "Outdoor avg: ${round1(outdoorTemp)}°F / ${round1(outdoorRH)}% RH / DP ${round1(outdoor.dewPointF)}°F / AH ${round1(outdoor.absoluteHumidity)} g/m³\n\n" +
        "Drying score: ${round1(dryingScore)} g/m³\n" +
        "Comfort score: ${round1(comfortScore)}°F\n" +
        "Reason: ${reason}"

    notifier.each { n ->
        n.deviceNotification(msg)
    }

    state.lastOverall = overall
}

Double round1(value) {
    return Math.round((value as Double) * 10.0) / 10.0
}

void debugLog(String message) {
    if (enableDebugLogging) {
        log.debug message
    }
}
