package com.github.trunone.drive_guard

import com.github.trunone.drive_guard.opendata.CameraKind
import com.github.trunone.drive_guard.opendata.DatexParser
import com.github.trunone.drive_guard.opendata.EvCharger
import com.github.trunone.drive_guard.opendata.GeoUtils
import com.github.trunone.drive_guard.opendata.MatrixSignsParser
import com.github.trunone.drive_guard.opendata.NdwTrafficSignsClient
import com.github.trunone.drive_guard.opendata.OpenDataAlertEngine
import com.github.trunone.drive_guard.opendata.OpenDataSnapshot
import com.github.trunone.drive_guard.opendata.OpenMeteoClient
import com.github.trunone.drive_guard.opendata.OverpassClient
import com.github.trunone.drive_guard.opendata.OsrmClient
import com.github.trunone.drive_guard.opendata.PdokGeocoder
import com.github.trunone.drive_guard.opendata.RdwParkingClient
import com.github.trunone.drive_guard.opendata.RdwParkingZoneIndex
import com.github.trunone.drive_guard.opendata.RoadEvent
import com.github.trunone.drive_guard.opendata.RoadEventCategory
import com.github.trunone.drive_guard.opendata.SpeedCameraAlert
import com.github.trunone.drive_guard.opendata.SpeedLimitResolver
import com.github.trunone.drive_guard.opendata.SpeedLimitSign
import com.github.trunone.drive_guard.opendata.TravelTimeParser
import com.github.trunone.drive_guard.opendata.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class OpenDataParsersTest {

    // ---------------------------------------------------------------------------------------------
    // DATEX II
    // ---------------------------------------------------------------------------------------------

    private val datexSample = """
        <?xml version="1.0" encoding="UTF-8"?>
        <mc:messageContainer xmlns:sit="http://datex2.eu/schema/3/situation" xmlns:mc="http://datex2.eu/schema/3/messageContainer"
            xmlns:loc="http://datex2.eu/schema/3/locationReferencing" xmlns:com="http://datex2.eu/schema/3/common"
            xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
          <mc:payload>
            <sit:situation id="S_ACC">
              <sit:overallSeverity>high</sit:overallSeverity>
              <sit:situationRecord xsi:type="sit:Accident" id="R1">
                <sit:locationReference xsi:type="loc:PointLocation">
                  <loc:pointByCoordinates><loc:pointCoordinates><loc:latitude>52.33309</loc:latitude><loc:longitude>4.9306264</loc:longitude></loc:pointCoordinates></loc:pointByCoordinates>
                </sit:locationReference>
                <sit:accidentType>accident</sit:accidentType>
              </sit:situationRecord>
            </sit:situation>
            <sit:situation id="S_JAM">
              <sit:overallSeverity>medium</sit:overallSeverity>
              <sit:situationRecord xsi:type="sit:AbnormalTraffic" id="R2">
                <sit:impact><sit:delays><sit:delayTimeValue>1481.0</sit:delayTimeValue></sit:delays></sit:impact>
                <sit:locationReference xsi:type="loc:ItineraryByIndexedLocations">
                  <loc:locationContainedInItinerary><loc:location><loc:gmlLineString><loc:posList>51.802628 4.463416 51.803684 4.466015</loc:posList></loc:gmlLineString></loc:location></loc:locationContainedInItinerary>
                </sit:locationReference>
                <sit:abnormalTrafficType>stationaryTraffic</sit:abnormalTrafficType>
                <sit:queueLength>3900</sit:queueLength>
              </sit:situationRecord>
            </sit:situation>
            <sit:situation id="S_SPEED">
              <sit:overallSeverity>medium</sit:overallSeverity>
              <sit:situationRecord xsi:type="sit:SpeedManagement" id="R3">
                <sit:locationReference xsi:type="loc:PointLocation">
                  <loc:pointByCoordinates><loc:pointCoordinates><loc:latitude>51.293414</loc:latitude><loc:longitude>3.832958</loc:longitude></loc:pointCoordinates></loc:pointByCoordinates>
                </sit:locationReference>
                <sit:speedManagementType>speedRestrictionInOperation</sit:speedManagementType>
                <sit:temporarySpeedLimit>50.0</sit:temporarySpeedLimit>
              </sit:situationRecord>
            </sit:situation>
            <sit:situation id="S_WORK">
              <sit:overallSeverity>medium</sit:overallSeverity>
              <sit:situationRecord xsi:type="sit:RoadOrCarriagewayOrLaneManagement" id="R4">
                <sit:validity><com:validityTimeSpecification><com:overallEndTime>2027-03-30T21:59:00Z</com:overallEndTime></com:validityTimeSpecification></sit:validity>
                <sit:impact><sit:numberOfLanesRestricted>1</sit:numberOfLanesRestricted><sit:numberOfOperationalLanes>2</sit:numberOfOperationalLanes></sit:impact>
                <sit:cause><sit:causeType>roadMaintenance</sit:causeType></sit:cause>
                <sit:locationReference xsi:type="loc:PointLocation">
                  <loc:pointByCoordinates><loc:pointCoordinates><loc:latitude>51.953022</loc:latitude><loc:longitude>5.127962</loc:longitude></loc:pointCoordinates></loc:pointByCoordinates>
                </sit:locationReference>
                <sit:roadOrCarriagewayOrLaneManagementType>laneClosures</sit:roadOrCarriagewayOrLaneManagementType>
              </sit:situationRecord>
            </sit:situation>
            <sit:situation id="S_SHOULDER">
              <sit:overallSeverity>low</sit:overallSeverity>
              <sit:situationRecord xsi:type="sit:RoadOrCarriagewayOrLaneManagement" id="R5">
                <sit:locationReference xsi:type="loc:PointLocation">
                  <loc:pointByCoordinates><loc:pointCoordinates><loc:latitude>52.144584</loc:latitude><loc:longitude>5.409687</loc:longitude></loc:pointCoordinates></loc:pointByCoordinates>
                </sit:locationReference>
                <sit:roadOrCarriagewayOrLaneManagementType>hardShoulderRunningInOperation</sit:roadOrCarriagewayOrLaneManagementType>
              </sit:situationRecord>
            </sit:situation>
          </mc:payload>
        </mc:messageContainer>
    """.trimIndent()

    @Test
    fun testDatexParserExtractsEvents() {
        val events = DatexParser.parse(ByteArrayInputStream(datexSample.toByteArray()))
        assertEquals(5, events.size)

        val accident = events.first { it.id == "S_ACC" }
        assertEquals(RoadEventCategory.ACCIDENT, accident.category)
        assertEquals("Accident", accident.title)
        assertEquals(Severity.CRITICAL, accident.severity)
        assertEquals(52.33309, accident.lat, 1e-5)
        assertEquals(4.9306264, accident.lon, 1e-5)

        val jam = events.first { it.id == "S_JAM" }
        assertEquals(RoadEventCategory.JAM, jam.category)
        assertEquals("Stationary traffic", jam.title)
        assertEquals(3900, jam.queueLengthM)
        assertEquals(51.802628, jam.lat, 1e-5)
        assertEquals(4.463416, jam.lon, 1e-5)

        val speed = events.first { it.id == "S_SPEED" }
        assertEquals(RoadEventCategory.TEMP_SPEED_LIMIT, speed.category)
        assertEquals("Temporary speed limit 50 km/h", speed.title)
        assertEquals(50, speed.speedLimitKph)

        val work = events.first { it.id == "S_WORK" }
        assertEquals(RoadEventCategory.ROADWORKS, work.category)
        assertEquals("Roadworks – lane closure", work.title)
        assertTrue(work.detail.contains("1 of 3 lanes closed"))
        assertNotNull(work.endTimeMs)

        val shoulder = events.first { it.id == "S_SHOULDER" }
        assertEquals(RoadEventCategory.SHOULDER_RUNNING, shoulder.category)
        assertEquals(Severity.INFO, shoulder.severity)
    }

    // ---------------------------------------------------------------------------------------------
    // Matrix signs
    // ---------------------------------------------------------------------------------------------

    @Test
    fun testMatrixSignsParserKeepsLatestStatePerSign() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <NdwVms xmlns="http://variable_message_sign.trafficmanagementinfo.publicatie.hwn.rws.nl/1.1">
              <variable_message_sign_events>
                <event>
                  <ts_event>2025-03-05T11:10:07.999Z</ts_event><ts_state>2025-03-05T11:10:07.999Z</ts_state>
                  <sign_id><uuid>uuid-A</uuid></sign_id>
                  <lanelocation><road>N7</road><carriageway>R</carriageway><lane>1</lane><km>195.28</km></lanelocation>
                </event>
                <event>
                  <ts_event>2026-12-15T16:36:19.994Z</ts_event><ts_state>2026-12-15T16:36:19.000Z</ts_state>
                  <sign_id><uuid>uuid-A</uuid></sign_id>
                  <display><speedlimit flashing="false" red_ring="true">80</speedlimit></display>
                </event>
                <event>
                  <ts_event>2026-12-15T17:00:00.000Z</ts_event><ts_state>2026-12-15T16:59:59.000Z</ts_state>
                  <sign_id><uuid>uuid-B</uuid></sign_id>
                  <lanelocation><road>A2</road><carriageway>L</carriageway><lane>2</lane><km>134.96</km></lanelocation>
                  <display><lane_closed/></display>
                </event>
                <event>
                  <ts_event>2026-12-15T17:05:00.000Z</ts_event><ts_state>2026-12-15T17:04:59.000Z</ts_state>
                  <sign_id><uuid>uuid-C</uuid></sign_id>
                  <lanelocation><road>A1</road><carriageway>R</carriageway><lane>1</lane><km>10.0</km></lanelocation>
                  <display><speedlimit>100</speedlimit></display>
                </event>
                <event>
                  <ts_event>2026-12-15T17:10:00.000Z</ts_event><ts_state>2026-12-15T17:09:59.000Z</ts_state>
                  <sign_id><uuid>uuid-C</uuid></sign_id>
                  <display><blank/></display>
                </event>
              </variable_message_sign_events>
            </NdwVms>
        """.trimIndent()
        val res = MatrixSignsParser.parse(ByteArrayInputStream(xml.toByteArray()))
        assertEquals(3, res.totalSigns)
        assertEquals(2, res.activeSigns.size)
        val a = res.activeSigns.first { it.road == "N7" }
        assertEquals(80, a.speedLimitKph)
        assertEquals("80 km/h", a.displays)
        assertEquals("N7", a.road)
        assertEquals("R", a.carriageway)
        assertEquals(195.28, a.km, 0.001)
        val b = res.activeSigns.first { it.road == "A2" }
        assertNull(b.speedLimitKph)
        assertEquals("Lane closed", b.displays)
        assertEquals(1, b.lanesClosed)
        // uuid-C's latest state is blank, so it must not appear in the active list.
        assertTrue(res.activeSigns.none { it.road == "A1" })
    }

    // ---------------------------------------------------------------------------------------------
    // Travel times
    // ---------------------------------------------------------------------------------------------

    @Test
    fun testTravelTimeParserKeepsTopDelays() {
        val xml = """
            <Body><d2LogicalModel><payload><siteMeasurements>
              <measurementSiteReference id="RWS09_RWS100878_4"/>
              <measuredValue><measuredValue><basicData><travelTime><duration>3593.4</duration></travelTime></basicData>
                <measuredValueExtension><measuredValueExtended><basicDataReferenceValue><travelTimeData><travelTime><duration>1672.1</duration></travelTime></travelTimeData></basicDataReferenceValue></measuredValueExtended></measuredValueExtension>
              </measuredValue></measuredValue>
            </siteMeasurements>
            <siteMeasurements>
              <measurementSiteReference id="PNB05_BRE_Keizerstraat_N01"/>
              <measuredValue><measuredValue><basicData><travelTime><duration>27.77</duration></travelTime></basicData>
                <measuredValueExtension><measuredValueExtended><basicDataReferenceValue><travelTimeData><travelTime><duration>21.41</duration></travelTime></travelTimeData></basicDataReferenceValue></measuredValueExtended></measuredValueExtension>
              </measuredValue></measuredValue>
            </siteMeasurements>
            <siteMeasurements>
              <measurementSiteReference id="RWS08_2_HRR_142.6"/>
              <measuredValue><measuredValue><basicData><travelTime><duration>499.9</duration></travelTime></basicData>
                <measuredValueExtension><measuredValueExtended><basicDataReferenceValue><travelTimeData><travelTime><duration>19.9</duration></travelTime></travelTimeData></basicDataReferenceValue></measuredValueExtended></measuredValueExtension>
              </measuredValue></measuredValue>
            </siteMeasurements>
            <siteMeasurements>
              <measurementSiteReference id="NEGATIVE"/>
              <measuredValue><measuredValue><basicData><travelTime><duration>-1</duration></travelTime></basicData>
                <measuredValueExtension><measuredValueExtended><basicDataReferenceValue><travelTimeData><travelTime><duration>20</duration></travelTime></travelTimeData></basicDataReferenceValue></measuredValueExtended></measuredValueExtension>
              </measuredValue></measuredValue>
            </siteMeasurements>
            </payload></d2LogicalModel></Body>
        """.trimIndent()
        val res = TravelTimeParser.parse(ByteArrayInputStream(xml.toByteArray()), 2)
        assertEquals(4, res.totalSites)
        assertEquals(2, res.topDelays.size)
        assertEquals("RWS09_RWS100878_4", res.topDelays[0].id)
        assertEquals(1921, res.topDelays[0].delaySec)
        assertEquals(115, res.topDelays[0].delayPercent)
        assertEquals("2 HRR 142.6", res.topDelays[1].name)
        assertEquals(480, res.topDelays[1].delaySec)
        assertEquals("BRE Keizerstraat N01", TravelTimeParser.prettyName("PNB05_BRE_Keizerstraat_N01"))
    }

    // ---------------------------------------------------------------------------------------------
    // Wegkenmerken speed signs
    // ---------------------------------------------------------------------------------------------

    @Test
    fun testNdwSpeedSignsParse() {
        val json = """
            {"type":"FeatureCollection","features":[
              {"type":"Feature","id":"s1","geometry":{"type":"Point","coordinates":[4.98259,52.3422]},
               "properties":{"rvvCode":"A1","blackCode":"100","status":"PLACED","roadName":"Rijksweg A1","townName":"Diemen","bearing":323}},
              {"type":"Feature","id":"s2","geometry":{"type":"Point","coordinates":[5.12,52.09]},
               "properties":{"rvvCode":"A1","blackCode":"30","status":"REMOVED","roadName":"Oudegracht","townName":"Utrecht"}},
              {"type":"Feature","id":"s3","geometry":{"type":"Point","coordinates":[5.13,52.095]},
               "properties":{"rvvCode":"A1","blackCode":"50","status":"PLACED","roadName":"Biltstraat","townName":"Utrecht","bearing":90}},
              {"type":"Feature","id":"s4","geometry":{"type":"Point","coordinates":[5.13,52.095]},
               "properties":{"rvvCode":"G1","blackCode":"50","status":"PLACED","roadName":"Wrong code"}}
            ]}
        """.trimIndent()
        val signs = NdwTrafficSignsClient.parse(json)
        assertEquals(2, signs.size)
        assertEquals(100, signs[0].speedKph)
        assertEquals("Rijksweg A1", signs[0].roadName)
        assertEquals(52.3422, signs[0].lat, 1e-5)
        assertEquals(4.98259, signs[0].lon, 1e-5)
        assertEquals(50, signs[1].speedKph)
        assertEquals("Utrecht", signs[1].townName)
    }

    // ---------------------------------------------------------------------------------------------
    // Overpass
    // ---------------------------------------------------------------------------------------------

    @Test
    fun testOverpassParseCamerasEnforcementAndEv() {
        val json = """
            {"version":0.6,"elements":[
              {"type":"node","id":10,"lat":52.0869,"lon":5.1002,"tags":{"highway":"speed_camera","maxspeed":"50","direction":"30"}},
              {"type":"relation","id":20,"center":{"lat":52.0581,"lon":5.1114},"tags":{"type":"enforcement","enforcement":"average_speed","maxspeed":"100","name":"Trajectcontrole A12"}},
              {"type":"node","id":30,"lat":52.0924,"lon":5.1230,"tags":{"amenity":"charging_station","capacity":"2","operator":"PitPoint","socket:type2:output":"11 kW"}},
              {"type":"way","id":40,"center":{"lat":52.09,"lon":5.12},"tags":{"amenity":"charging_station","name":"Fast charger","capacity":"4","socket:ccs:output":"150 kW"}},
              {"type":"node","id":50,"lat":52.09,"lon":5.12,"tags":{"amenity":"cafe"}}
            ]}
        """.trimIndent()
        val res = OverpassClient.parse(json)
        assertEquals(2, res.cameras.size)
        val cam = res.cameras.first { it.kind == CameraKind.FIXED }
        assertEquals(50, cam.maxSpeedKph)
        assertEquals("Speed camera (50 km/h)", cam.name)
        val avg = res.cameras.first { it.kind == CameraKind.AVERAGE_SPEED }
        assertEquals("Trajectcontrole A12", avg.name)
        assertEquals(100, avg.maxSpeedKph)
        assertEquals(52.0581, avg.lat, 1e-5)
        assertEquals(2, res.evChargers.size)
        val ev = res.evChargers.first { it.operator == "PitPoint" }
        assertEquals(2, ev.capacity)
        assertEquals(11.0, ev.powerKw!!, 0.01)
        val fast = res.evChargers.first { it.name == "Fast charger" }
        assertEquals(150.0, fast.powerKw!!, 0.01)
    }

    @Test
    fun testOverpassQueryContainsAroundFilters() {
        val q = OverpassClient.buildQuery(52.09, 5.12)
        assertTrue(q.contains("around:8000,52.090000,5.120000"))
        assertTrue(q.contains("highway\"=\"speed_camera"))
        assertTrue(q.contains("average_speed"))
        assertTrue(q.contains("amenity\"=\"charging_station"))
        assertTrue(q.contains("around:2200,52.090000,5.120000"))
    }

    // ---------------------------------------------------------------------------------------------
    // RDW parking
    // ---------------------------------------------------------------------------------------------

    @Test
    fun testRdwGaragesParse() {
        val json = """
            [{"areamanagerid":"2448","areaid":"957_P5",
              "location":{"latitude":"51.1935387","longitude":"5.9839802","human_address":"{}"},
              "areadesc":"P5 Roercenter (Roermond)","startdataarea":"20140101","enddataarea":"29991231","usageid":"GARAGEP"}]
        """.trimIndent()
        val list = RdwParkingClient.parseGarages(json)
        assertEquals(1, list.size)
        assertEquals("P5 Roercenter (Roermond)", list[0].name)
        assertEquals("Parking garage", list[0].usage)
        assertEquals(51.1935387, list[0].lat, 1e-6)
        assertEquals(5.9839802, list[0].lon, 1e-6)
    }

    @Test
    fun testRdwParkingZoneWktAndLookup() {
        val rings = RdwParkingZoneIndex.parseWktPolygons(
            "POLYGON ((5.0 52.0, 5.1 52.0, 5.1 52.1, 5.0 52.1, 5.0 52.0), (5.02 52.02, 5.03 52.02, 5.03 52.03, 5.02 52.03, 5.02 52.02))"
        )
        assertEquals(2, rings.size)
        assertTrue(GeoUtils.pointInPolygon(52.05, 5.05, rings[0]))
        val zone = RdwParkingZoneIndex(
            areaNames = mapOf("1|A" to "Centrum"),
            areaUsage = mapOf("1|A" to "BETAALDP"),
            areaRegulationId = mapOf("1|A" to "REG1"),
            regulationNames = mapOf("1|REG1" to "Maandag t/m zaterdag 09:00-18:00"),
            usageNames = mapOf("BETAALDP" to "Betaald parkeren"),
            polygons = mapOf("1|A" to rings)
        )
        val found = zone.findZone(52.05, 5.05)
        assertNotNull(found)
        assertEquals("Centrum", found!!.areaName)
        assertEquals("Betaald parkeren", found.usage)
        assertEquals("Maandag t/m zaterdag 09:00-18:00", found.regulation)
        // Inside the hole -> no zone
        assertNull(zone.findZone(52.025, 5.025))
        // Outside -> no zone
        assertNull(zone.findZone(52.2, 5.2))
    }

    // ---------------------------------------------------------------------------------------------
    // Open-Meteo
    // ---------------------------------------------------------------------------------------------

    @Test
    fun testOpenMeteoParseAndRoadRisk() {
        val json = """
            {"latitude":52.09,"longitude":5.12,
             "current":{"time":"2026-12-21T18:00","interval":900,"temperature_2m":7.9,"apparent_temperature":5.7,
               "precipitation":0.00,"weather_code":3,"wind_speed_10m":7.9,"wind_gusts_10m":20.2,
               "wind_direction_10m":180,"visibility":50000.00,"relative_humidity_2m":89,"is_day":0},
             "hourly":{"time":["2026-12-21T17:00","2026-12-21T18:00","2026-12-21T19:00","2026-12-21T20:00","2026-12-21T21:00","2026-12-21T22:00","2026-12-21T23:00","2026-12-22T00:00","2026-12-22T01:00"],
               "precipitation_probability":[10,20,55,70,30,10,5,0,0],
               "precipitation":[0,0,0.4,0.8,0.1,0,0,0,0],
               "temperature_2m":[7.4,7.9,7.5,7.1,6.9,6.5,6.2,5.9,5.5],
               "weather_code":[3,3,61,63,61,3,3,2,8]}}
        """.trimIndent()
        val w = OpenMeteoClient.parse(json)
        assertEquals(7.9, w.temperatureC, 0.001)
        assertEquals("Overcast", w.description)
        assertEquals("☁️", w.icon)
        assertEquals(55, w.precipProbabilityNextHour)
        assertEquals(8, w.hourly.size)
        assertEquals("18:00", w.hourly[0].timeLabel)
        assertEquals(20, w.hourly[0].precipProbability)
        assertEquals(55, w.hourly[1].precipProbability)
        assertNull(w.roadRisk)
        assertEquals("Risk of slippery roads (ice/snow)", OpenMeteoClient.roadRisk(0.5, 61, 10.0, 5000.0, 0.5, 10))
        assertEquals("Fog – reduced visibility", OpenMeteoClient.roadRisk(8.0, 45, 10.0, 400.0, 0.0, 0))
        assertEquals("Heavy rain – poor visibility", OpenMeteoClient.roadRisk(12.0, 65, 10.0, 5000.0, 5.0, 80))
        assertNotNull(OpenMeteoClient.roadRisk(12.0, 3, 85.0, 5000.0, 0.0, 0))
    }

    // ---------------------------------------------------------------------------------------------
    // PDOK + OSRM
    // ---------------------------------------------------------------------------------------------

    @Test
    fun testPdokParse() {
        val json = """
            {"response":{"numFound":2,"docs":[
              {"type":"weg","weergavenaam":"Domplein, Utrecht","id":"weg-1","centroide_ll":"POINT(5.1216017 52.09072066)"},
              {"type":"adres","weergavenaam":"Domplein 21B, Utrecht","id":"adr-2","centroide_ll":"POINT(5.1217 52.0908)"},
              {"type":"weg","weergavenaam":"Domplein, Utrecht","id":"dup","centroide_ll":"POINT(5.1216017 52.09072066)"},
              {"type":"plaats","weergavenaam":"No coordinates","id":"x"}
            ]}}
        """.trimIndent()
        val res = PdokGeocoder.parse(json)
        assertEquals(2, res.size)
        assertEquals("Domplein, Utrecht", res[0].name)
        assertEquals(52.09072066, res[0].lat, 1e-6)
        assertEquals(5.1216017, res[0].lon, 1e-6)
        assertTrue(PdokGeocoder.buildUrl("Domplein Utrecht").contains("q=Domplein+Utrecht"))
    }

    @Test
    fun testOsrmParse() {
        val json = """
            {"code":"Ok","routes":[{"distance":54234.5,"duration":2310.0,
              "geometry":{"type":"LineString","coordinates":[[5.1214,52.0907],[5.15,52.10],[5.2913,52.1326]]},
              "legs":[{"steps":[
                {"distance":120.0,"duration":20.0,"name":"Vredenburg","maneuver":{"type":"depart","modifier":"north"}},
                {"distance":5000.0,"duration":300.0,"name":"A2","ref":"A2","maneuver":{"type":"turn","modifier":"right"}},
                {"distance":3000.0,"duration":180.0,"name":"","maneuver":{"type":"roundabout","modifier":"straight","exit":2}},
                {"distance":0.0,"duration":0.0,"name":"","maneuver":{"type":"arrive","modifier":"left"}}
              ]}]}]}
        """.trimIndent()
        val route = OsrmClient.parse(json, "Domplein, Utrecht", LatLon(52.1326, 5.2913))
        assertEquals(54234.5, route.distanceM, 0.01)
        assertEquals(2310.0, route.durationSec, 0.01)
        assertEquals(3, route.geometry.size)
        assertEquals(52.0907, route.geometry[0].lat, 1e-5)
        assertEquals(5.1214, route.geometry[0].lon, 1e-5)
        assertEquals(4, route.steps.size)
        assertEquals("Head north on Vredenburg", route.steps[0].instruction)
        assertEquals("Turn right onto A2", route.steps[1].instruction)
        assertEquals("At the roundabout, take exit 2", route.steps[2].instruction)
        assertEquals("Arrive at destination", route.steps[3].instruction)
        assertTrue(OsrmClient.buildUrl(LatLon(52.0907, 5.1214), LatLon(52.1326, 5.2913)).contains("5.121400,52.090700;5.291300,52.132600"))
    }

    // ---------------------------------------------------------------------------------------------
    // Speed limit resolver + alert engine
    // ---------------------------------------------------------------------------------------------

    private fun sign(id: String, speed: Int, lat: Double, lon: Double) =
        SpeedLimitSign(id, speed, "N230", "Utrecht", lat, lon)

    @Test
    fun testSpeedLimitResolver() {
        // 52.0907, 5.1214 approx: 0.0001 deg lat = 11.1 m
        val signs = listOf(
            sign("near-80", 80, 52.0912, 5.1214),   // ~55 m away
            sign("far-30", 30, 52.1000, 5.1214)     // ~1 km away -> ignored
        )
        val r1 = SpeedLimitResolver.resolve(52.0907, 5.1214, signs, emptyList())
        assertEquals(80, r1.limitKph)
        assertTrue(r1.sources.any { it.contains("Sign 80") })

        val temp = RoadEvent(
            id = "t1", category = RoadEventCategory.TEMP_SPEED_LIMIT, title = "Temporary speed limit 50 km/h",
            detail = "", lat = 52.0910, lon = 5.1214, severity = Severity.WARNING, speedLimitKph = 50
        )
        val r2 = SpeedLimitResolver.resolve(52.0907, 5.1214, signs, listOf(temp))
        assertEquals(50, r2.limitKph)
        assertEquals(2, r2.sources.size)

        val r3 = SpeedLimitResolver.resolve(52.2, 5.3, signs, emptyList())
        assertNull(r3.limitKph)
    }

    @Test
    fun testAlertEngineRulesAndDedupe() {
        val engine = OpenDataAlertEngine()
        val snap = OpenDataSnapshot(
            hasLocation = true, userLat = 52.09, userLon = 5.12, speedKmh = 62f,
            currentSpeedLimitKph = 50,
            speedCameras = listOf(
                SpeedCameraAlert("c1", CameraKind.FIXED, "Speed camera", 50, 52.092, 5.12, 260f),
                SpeedCameraAlert("c2", CameraKind.FIXED, "Far camera", 50, 52.2, 5.12, 12000f)
            ),
            events = listOf(
                RoadEvent("j1", RoadEventCategory.JAM, "Stationary traffic", "", 52.10, 5.12, Severity.WARNING, queueLengthM = 3900, distanceM = 1250f),
                RoadEvent("w1", RoadEventCategory.ROADWORKS, "Roadworks", "", 52.2, 5.12, Severity.WARNING, distanceM = 2500f)
            )
        )
        val active = engine.activeAlerts(snap)
        val keys = active.map { it.key }
        assertTrue(keys.contains("camera_FIXED_c1"))
        assertTrue(keys.contains("jam_j1"))
        assertTrue(keys.contains("overspeed_50"))
        assertFalse(keys.any { it.contains("w1") }) // roadworks 2.5 km away -> outside 1 km radius
        assertFalse(keys.any { it.contains("c2") })
        assertEquals("Speed camera in 260 m (50 km/h)", active.first { it.key == "camera_FIXED_c1" }.message)
        assertTrue(active.first { it.key == "jam_j1" }.message.contains("Traffic jam in 1.3 km (queue 3.9 km)"))

        // CRITICAL overspeed (> limit + 20) sorts before warnings
        val fast = snap.copy(speedKmh = 75f)
        assertEquals("overspeed_50", engine.activeAlerts(fast).first().key)
        assertTrue(engine.activeAlerts(fast).first().severity == Severity.CRITICAL)

        val first = engine.newAlerts(snap, 1_000L)
        assertTrue(first.any { it.key == "camera_FIXED_c1" })
        // Re-announcing within TTL is suppressed...
        assertTrue(engine.newAlerts(snap, 20_000L).none { it.key == "camera_FIXED_c1" })
        // ...until the camera TTL (120 s) elapses.
        assertTrue(engine.newAlerts(snap, 1_000L + 121_000L).any { it.key == "camera_FIXED_c1" })
    }

    @Test
    fun testGeoUtils() {
        // Utrecht Domplein -> Amsterdam Centraal ~ 34 km
        val d = GeoUtils.distanceMeters(52.0907, 5.1214, 52.3791, 4.9003)
        assertTrue(d in 34000.0..39000.0)
        val bbox = GeoUtils.boundingBox(52.09, 5.12, 1000.0)
        assertTrue(bbox[0] < 52.09 && bbox[2] > 52.09 && bbox[1] < 5.12 && bbox[3] > 5.12)
        val line = listOf(LatLon(52.0, 5.0), LatLon(52.0, 5.1))
        val dist = GeoUtils.distanceToPolylineMeters(52.001, 5.05, line)
        assertTrue(dist in 100.0..120.0)
    }
}
