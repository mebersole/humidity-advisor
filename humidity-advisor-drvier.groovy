metadata {
    definition(
        name: "Humidity Advisor Device",
        namespace: "mark.home",
        author: "Mark Ebersole"
    ) {
        capability "Sensor"
        capability "Refresh"
        capability "Actuator"

        attribute "windowRecommendation", "string"
        attribute "dehumidifierRecommendation", "string"
        attribute "overallRecommendation", "string"
        attribute "reason", "string"

        attribute "indoorDewPoint", "number"
        attribute "outdoorDewPoint", "number"
        attribute "indoorAbsoluteHumidity", "number"
        attribute "outdoorAbsoluteHumidity", "number"
        attribute "dryingScore", "number"
        attribute "comfortScore", "number"

        command "evaluate"
    }
}

def installed() {
    sendEvent(name: "overallRecommendation", value: "Waiting for data")
}

def evaluate() {
    parent?.evaluateNow()
}

def updateAdvisor(Map data) {
    data.each { k, v ->
        sendEvent(name: k.toString(), value: v)
    }
}
