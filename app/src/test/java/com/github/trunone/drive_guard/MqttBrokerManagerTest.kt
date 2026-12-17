package com.github.trunone.drive_guard

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.trunone.drive_guard.data.AppDatabase
import com.github.trunone.drive_guard.data.TrafficLightRepository
import com.github.trunone.drive_guard.mqtt.MqttBrokerManager
import com.github.trunone.drive_guard.mqtt.iVriPayloadParser
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MqttBrokerManagerTest {

    private lateinit var db: AppDatabase
    private lateinit var repository: TrafficLightRepository

    @Before
    fun setup() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java
        ).allowMainThreadQueries().build()
        repository = TrafficLightRepository(db.trafficLightDao())
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun testPayloadParsingNormalState() {
        val payload = """
            {
                "intersection_id": "VRI_HAAG_01",
                "lane_id": "LANE_02",
                "color": "RED",
                "countdown_seconds": 18,
                "emergency_vehicle": false
            }
        """.trimIndent()

        val entity = iVriPayloadParser.parsePayload("nl/vri/region_haaglanden/VRI_HAAG_01/state", payload)

        assertNotNull(entity)
        assertEquals("VRI_HAAG_01", entity?.intersectionId)
        assertEquals("LANE_02", entity?.laneId)
        assertEquals("RED", entity?.currentColor)
        assertEquals(18, entity?.countdownSeconds)
        assertFalse(entity!!.emergencyOverrideActive)
    }

    @Test
    fun testPayloadParsingEmergencyOverride() {
        val payload = """
            {
                "intersectionId": "VRI_AMST_05",
                "laneId": "LANE_01",
                "state": "PROTECTED_MOVEMENT_ALLOWED",
                "timeToChange": 5,
                "emergencyVehicle": true
            }
        """.trimIndent()

        val entity = iVriPayloadParser.parsePayload("nl/vri/region_amsterdam/VRI_AMST_05/state", payload)

        assertNotNull(entity)
        assertEquals("VRI_AMST_05", entity?.intersectionId)
        assertEquals("LANE_01", entity?.laneId)
        assertEquals("GREEN", entity?.currentColor)
        assertEquals(5, entity?.countdownSeconds)
        assertTrue(entity!!.emergencyOverrideActive)
    }

    @Test
    fun testPayloadParsingInvalidJson() {
        val entity = iVriPayloadParser.parsePayload("nl/vri/topic", "invalid_json_{")
        assertNull(entity)
    }

    @Test
    fun testTopicSubscriptionUpdate() {
        val manager = MqttBrokerManager(repository)
        manager.updateRegionSubscription("nl/vri/region_haaglanden")

        assertEquals("nl/vri/region_haaglanden/+/#", manager.currentSubscribedTopic)
    }

    @Test
    fun testDefaultBrokerUriUsesTls() {
        assertTrue(MqttBrokerManager.DEFAULT_BROKER_URI.startsWith("ssl://"))
    }

    @Test
    fun testPayloadParsingNumericStrings() {
        val payload = """{"intersection_id":"VRI_1","lane_id":"L1","color":"GREEN","countdown_seconds":"18","emergency_vehicle":"true"}"""
        val entity = iVriPayloadParser.parsePayload("nl/vri/tile_520_43/VRI_1/state", payload)
        assertNotNull(entity)
        assertEquals(18, entity!!.countdownSeconds)
        assertTrue(entity.emergencyOverrideActive)
        assertEquals("GREEN", entity.currentColor)
    }

    @Test
    fun testParseIntersectionWithCoordinates() {
        val payload = """{"intersection_id":"VRI_HAAG_01","latitude":52.07865,"longitude":"4.31005"}"""
        val intersection = iVriPayloadParser.parseIntersection("nl/vri/tile_520_43/VRI_HAAG_01/state", payload, "nl/vri/tile_520_43")
        assertNotNull(intersection)
        assertEquals("VRI_HAAG_01", intersection!!.id)
        assertEquals(52.07865, intersection.latitude, 1e-6)
        assertEquals(4.31005, intersection.longitude, 1e-6)
        assertEquals("nl/vri/tile_520_43", intersection.regionTopicTag)
    }

    @Test
    fun testParseIntersectionNestedLocationAndTopicFallback() {
        val payload = """{"intersectionId":"VRI_2","location":{"lat":"52.1","lng":4.4}}"""
        val intersection = iVriPayloadParser.parseIntersection("nl/vri/tile_521_44/VRI_2/state", payload)
        assertNotNull(intersection)
        assertEquals("VRI_2", intersection!!.id)
        assertEquals(52.1, intersection.latitude, 1e-6)
        assertEquals(4.4, intersection.longitude, 1e-6)
        assertEquals("nl/vri/tile_521_44", intersection.regionTopicTag)
    }

    @Test
    fun testParseIntersectionWithoutCoordinatesReturnsNull() {
        val payload = """{"intersection_id":"VRI_3","color":"RED"}"""
        assertNull(iVriPayloadParser.parseIntersection("nl/vri/tile_520_43/VRI_3/state", payload))
    }

    @Test
    fun testParsedIntersectionCanBeStoredAndFoundAsNearest() = runBlocking {
        val intersection = iVriPayloadParser.parseIntersection(
            "nl/vri/tile_520_43/VRI_HAAG_01/state",
            """{"intersection_id":"VRI_HAAG_01","latitude":52.07865,"longitude":4.31005}""",
            "nl/vri/tile_520_43"
        )!!
        repository.saveIntersection(intersection)
        val nearest = repository.getNearestIntersectionSync(52.0786, 4.3100, 200.0)
        assertNotNull(nearest)
        assertEquals("VRI_HAAG_01", nearest!!.id)
    }
}
