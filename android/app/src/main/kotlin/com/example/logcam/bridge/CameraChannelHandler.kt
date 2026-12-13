package com.example.logcam.bridge

import com.example.logcam.camera.CameraCallback
import com.example.logcam.camera.CameraController
import com.example.logcam.curve.LogCurve
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel

class CameraChannelHandler(
    messenger: BinaryMessenger,
    private val controller: CameraController,
) : MethodChannel.MethodCallHandler, EventChannel.StreamHandler {

    companion object {
        const val COMMAND_CHANNEL = "com.example.logcam/commands"
        const val EVENT_CHANNEL = "com.example.logcam/events"
    }

    private val methodChannel = MethodChannel(messenger, COMMAND_CHANNEL)
    private val eventChannel = EventChannel(messenger, EVENT_CHANNEL)
    private var eventSink: EventChannel.EventSink? = null

    init {
        methodChannel.setMethodCallHandler(this)
        eventChannel.setStreamHandler(this)
    }

    fun emitEvent(event: Map<String, Any?>) {
        eventSink?.success(event)
    }

    override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
        eventSink = events
    }

    override fun onCancel(arguments: Any?) {
        eventSink = null
    }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "initialize" -> {
                val facing = call.argument<String>("facing")
                val logEnabled = call.argument<Boolean>("logEnabled") ?: true
                val strength = (call.argument<Number>("logStrength")?.toFloat())
                    ?: LogCurve.DEFAULT_STRENGTH
                val manualControls = call.argument<Map<String, Any?>>("manualControls")
                controller.initialize(facing, logEnabled, strength, manualControls, resultCallback(result))
            }

            "switchCamera" -> {
                val facing = call.argument<String>("facing")
                controller.switchCamera(facing, resultCallback(result))
            }

            "setLogSettings" -> {
                val enabled = call.argument<Boolean>("enabled") ?: true
                val strength = (call.argument<Number>("strength")?.toFloat())
                    ?: LogCurve.DEFAULT_STRENGTH
                controller.setLogSettings(enabled, strength, resultCallback(result))
            }

            "setManualControls" -> {
                val args = call.arguments as? Map<String, Any?> ?: emptyMap()
                controller.setManualControls(args, resultCallback(result))
            }

            "pausePreview" -> {
                controller.pausePreview(resultCallback(result))
            }

            "resumePreview" -> {
                controller.resumePreview(resultCallback(result))
            }

            "dispose" -> {
                controller.dispose()
                result.success(null)
            }

            else -> result.notImplemented()
        }
    }

    fun release() {
        methodChannel.setMethodCallHandler(null)
        eventChannel.setStreamHandler(null)
        eventSink = null
    }

    private fun resultCallback(result: MethodChannel.Result): CameraCallback =
        object : CameraCallback {
            override fun onSuccess(payload: Map<String, Any?>) {
                result.success(payload)
            }

            override fun onError(code: String, message: String) {
                result.error(code, message, null)
            }
        }
}
