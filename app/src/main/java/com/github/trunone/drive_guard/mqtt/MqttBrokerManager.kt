package com.github.trunone.drive_guard.mqtt

import android.util.Log
import com.github.trunone.drive_guard.data.TrafficLightRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.eclipse.paho.client.mqttv3.IMqttActionListener
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.IMqttToken
import org.eclipse.paho.client.mqttv3.MqttAsyncClient
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.util.UUID

/**
 * Manages the background MQTT connection to the iVRI broker, dynamic regional topic filtering,
 * bounded-concurrency message ingestion (signal state + intersection metadata -> Room) and a single
 * exponential-backoff reconnect loop.
 */
class MqttBrokerManager(
    private val repository: TrafficLightRepository,
    private val serverUri: String = DEFAULT_BROKER_URI,
    private val clientId: String = "driveguard_${UUID.randomUUID().toString().take(8)}",
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
) {

    private var client: MqttAsyncClient? = null
    @Volatile private var isConnected = false
    @Volatile private var closed = false
    @Volatile var currentSubscribedTopic: String? = null
        private set
    @Volatile private var regionTopicTag: String? = null

    private var reconnectDelayMs = 1000L
    private val maxReconnectDelayMs = 30000L
    private var reconnectJob: Job? = null
    private val processingSemaphore = Semaphore(MAX_CONCURRENT_MESSAGES)

    fun connect() {
        closed = false
        if (isConnected || client?.isConnected == true) return
        scope.launch(Dispatchers.IO) { openClient() }
    }

    private fun openClient() {
        if (closed) return
        closeClientQuietly()
        try {
            val mqttClient = MqttAsyncClient(serverUri, clientId, MemoryPersistence())
            client = mqttClient

            val options = MqttConnectOptions().apply {
                // A single reconnect mechanism (scheduleReconnectWithBackoff) avoids duplicate clients.
                isAutomaticReconnect = false
                isCleanSession = true
                connectionTimeout = 10
                keepAliveInterval = 30
            }

            mqttClient.setCallback(object : MqttCallbackExtended {
                override fun connectComplete(reconnect: Boolean, serverURI: String) {
                    Log.i(TAG, "MQTT Connected to $serverURI (reconnect: $reconnect)")
                    isConnected = true
                    reconnectDelayMs = 1000L // Reset backoff
                    currentSubscribedTopic?.let { topic -> subscribeToTopicInternal(topic) }
                }

                override fun connectionLost(cause: Throwable?) {
                    Log.w(TAG, "MQTT Connection lost: ${cause?.message}")
                    isConnected = false
                    scheduleReconnectWithBackoff()
                }

                override fun messageArrived(topic: String, message: MqttMessage) {
                    val payloadStr = String(message.payload)
                    val regionTag = regionTopicTag ?: ""
                    scope.launch(Dispatchers.Default) {
                        processingSemaphore.withPermit {
                            try {
                                iVriPayloadParser.parsePayload(topic, payloadStr)?.let { repository.saveTrafficLightState(it) }
                                iVriPayloadParser.parseIntersection(topic, payloadStr, regionTag)?.let { repository.saveIntersection(it) }
                            } catch (e: Exception) {
                                Log.w(TAG, "Failed to persist iVRI message on $topic: ${e.message}")
                            }
                        }
                    }
                }

                override fun deliveryComplete(token: IMqttDeliveryToken?) {}
            })

            mqttClient.connect(options, null, object : IMqttActionListener {
                override fun onSuccess(asyncActionToken: IMqttToken?) {
                    Log.i(TAG, "MQTT Connect action succeeded")
                    isConnected = true
                }

                override fun onFailure(asyncActionToken: IMqttToken?, exception: Throwable?) {
                    Log.e(TAG, "MQTT Connect action failed: ${exception?.message}")
                    isConnected = false
                    scheduleReconnectWithBackoff()
                }
            })
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize MQTT client: ${e.message}")
            scheduleReconnectWithBackoff()
        }
    }

    /** Dynamically updates regional topic filters; unsubscribes stale regional topics. */
    fun updateRegionSubscription(regionTopicTag: String) {
        val normalized = regionTopicTag.trim('/')
        if (normalized.isEmpty()) return
        this.regionTopicTag = normalized
        val newTopic = "$normalized/+/#"
        if (newTopic == currentSubscribedTopic) return

        val oldTopic = currentSubscribedTopic
        currentSubscribedTopic = newTopic

        scope.launch(Dispatchers.IO) {
            if (isConnected && client?.isConnected == true) {
                if (oldTopic != null) {
                    try {
                        client?.unsubscribe(oldTopic)
                        Log.i(TAG, "Unsubscribed from stale regional topic: $oldTopic")
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to unsubscribe from $oldTopic: ${e.message}")
                    }
                }
                subscribeToTopicInternal(newTopic)
            }
        }
    }

    private fun subscribeToTopicInternal(topic: String) {
        try {
            client?.subscribe(topic, 0, null, object : IMqttActionListener {
                override fun onSuccess(asyncActionToken: IMqttToken?) {
                    Log.i(TAG, "Subscribed to topic: $topic")
                }

                override fun onFailure(asyncActionToken: IMqttToken?, exception: Throwable?) {
                    Log.e(TAG, "Failed to subscribe to $topic: ${exception?.message}")
                }
            })
        } catch (e: Exception) {
            Log.e(TAG, "Error issuing subscribe for $topic: ${e.message}")
        }
    }

    private fun scheduleReconnectWithBackoff() {
        if (closed) return
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch(Dispatchers.IO) {
            val delayMs = reconnectDelayMs
            Log.i(TAG, "Attempting MQTT reconnection after ${delayMs}ms...")
            delay(delayMs)
            reconnectDelayMs = (delayMs * 2).coerceAtMost(maxReconnectDelayMs)
            reconnectJob = null
            openClient()
        }
    }

    private fun closeClientQuietly() {
        val old = client
        client = null
        if (old != null) {
            try {
                if (old.isConnected) old.disconnect()
            } catch (_: Exception) {
            }
            try {
                old.close()
            } catch (_: Exception) {
                try {
                    old.close(true)
                } catch (_: Exception) {
                }
            }
        }
    }

    fun disconnect() {
        closed = true
        reconnectJob?.cancel()
        reconnectJob = null
        scope.launch(Dispatchers.IO) {
            try {
                closeClientQuietly()
            } catch (e: Exception) {
                Log.e(TAG, "Error disconnecting MQTT client: ${e.message}")
            } finally {
                isConnected = false
            }
        }
    }

    companion object {
        private const val TAG = "MqttBrokerManager"
        private const val MAX_CONCURRENT_MESSAGES = 16
        /** TLS endpoint of the public HiveMQ broker (plaintext port 1883 is no longer used). */
        const val DEFAULT_BROKER_URI = "ssl://broker.hivemq.com:8883"
    }
}
