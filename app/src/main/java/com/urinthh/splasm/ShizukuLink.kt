package com.urinthh.splasm

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.IBinder
import android.widget.Toast
import rikka.shizuku.Shizuku

/** Keeps track of Shizuku and of the small service SPLASM runs through it. */
class ShizukuLink(private val activity: Activity, private val onChange: () -> Unit) {

    enum class State { NOT_INSTALLED, NOT_RUNNING, OUTDATED, NEEDS_PERMISSION, CONNECTING, CONNECTED }

    var state = State.NOT_RUNNING
        private set
    private var binding = false

    @Suppress("DEPRECATION")
    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(activity.packageName, ShellService::class.java.name))
            // stays running when SPLASM is closed, so the volume booster stays on
            .daemon(true)
            .processNameSuffix("shell")
            .version(activity.packageManager.getPackageInfo(activity.packageName, 0).versionCode)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder?) {
            if (binder != null && binder.pingBinder()) {
                Shell.service = IShellService.Stub.asInterface(binder)
                binding = false
            }
            refresh()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            Shell.service = null
            binding = false
            refresh()
        }
    }

    private val received = Shizuku.OnBinderReceivedListener { refresh() }
    private val dead = Shizuku.OnBinderDeadListener {
        Shell.service = null
        binding = false
        refresh()
    }
    private val answered = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }

    fun start() {
        Shizuku.addBinderReceivedListenerSticky(received)
        Shizuku.addBinderDeadListener(dead)
        Shizuku.addRequestPermissionResultListener(answered)
    }

    fun stop() {
        Shizuku.removeBinderReceivedListener(received)
        Shizuku.removeBinderDeadListener(dead)
        Shizuku.removeRequestPermissionResultListener(answered)
    }

    fun refresh() {
        state = when {
            !Shizuku.pingBinder() -> {
                Shell.service = null
                binding = false
                if (installed()) State.NOT_RUNNING else State.NOT_INSTALLED
            }
            Shizuku.isPreV11() -> State.OUTDATED
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> State.NEEDS_PERMISSION
            Shell.connected -> State.CONNECTED
            else -> {
                if (!binding) {
                    binding = true
                    runCatching { Shizuku.bindUserService(args, connection) }.onFailure { binding = false }
                }
                State.CONNECTING
            }
        }
        onChange()
    }

    /** What a tap on the status bar should do. */
    fun fix() {
        when (state) {
            State.NOT_INSTALLED ->
                open(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")))
            State.NOT_RUNNING, State.OUTDATED -> openShizuku()
            State.NEEDS_PERMISSION ->
                if (Shizuku.shouldShowRequestPermissionRationale()) openShizuku() else Shizuku.requestPermission(1)
            State.CONNECTING -> {
                binding = false
                refresh()
            }
            State.CONNECTED -> Unit
        }
    }

    private fun installed() =
        runCatching { activity.packageManager.getPackageInfo(PACKAGE, 0) }.isSuccess

    private fun openShizuku() = open(activity.packageManager.getLaunchIntentForPackage(PACKAGE))

    private fun open(intent: Intent?) {
        if (intent == null || runCatching { activity.startActivity(intent) }.isFailure) {
            Toast.makeText(activity, "Open the Shizuku app", Toast.LENGTH_SHORT).show()
        }
    }

    private companion object {
        const val PACKAGE = "moe.shizuku.privileged.api"
    }
}
