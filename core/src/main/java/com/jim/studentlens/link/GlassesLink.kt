package com.jim.studentlens.link

/**
 * A wireless connection between glasses and phone, for glasses that run
 * their own Android and app (see glasses-app). Not used with the tethered
 * Rokid glasses, which plug into the phone and need no link.
 *
 * The phone is the server (it waits for the glasses), the glasses are the
 * client (they connect to a chosen phone). Both sides use the same interface,
 * so the apps don't care which transport is in use, e.g. JSON over TCP on the
 * local network, or over Bluetooth Classic (RFCOMM) where the network keeps
 * devices apart. No implementation yet.
 */
interface GlassesLink {

    /** Short name for the UI and logs, e.g. "Wi-Fi" or "Bluetooth". */
    val name: String

    val isConnected: Boolean

    /** Starts listening (phone) or connecting (glasses). Returns immediately. */
    fun start(listener: Listener)

    /** Sends one message. Returns false if not connected or the send failed. */
    fun send(message: LinkMessage): Boolean

    fun stop()

    /** Called on a background thread. */
    interface Listener {
        fun onConnected(peer: String)
        fun onMessage(message: LinkMessage)
        fun onDisconnected(reason: String)
    }
}
