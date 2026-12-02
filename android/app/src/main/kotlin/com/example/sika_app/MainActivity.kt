package com.example.sika_app

import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.view.WindowManager
import androidx.core.content.FileProvider
import com.ryanheise.audioservice.AudioServiceActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.io.File

// AudioServiceActivity : nécessaire pour la lecture en arrière-plan.
class MainActivity : AudioServiceActivity() {
    private val transfer by lazy { LibraryTransfer(this) }
    private var outputChannel: MethodChannel? = null
    private var outputCallback: AudioDeviceCallback? = null

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        val messenger = flutterEngine.dartExecutor.binaryMessenger
        NewPipeBridge.register(messenger, applicationContext)
        transfer.register(messenger)
        registerOutput(messenger)

        // Stockage public : dossier Music et indexation par la médiathèque Android.
        MethodChannel(messenger, "youplay/media").setMethodCallHandler { call, result ->
            when (call.method) {
                "musicDir" -> result.success(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC).absolutePath,
                )
                "picturesDir" -> result.success(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES).absolutePath,
                )
                "scan" -> {
                    MediaStoreScan.scan(this, call.argument<String>("path")!!)
                    result.success(null)
                }
                else -> result.notImplemented()
            }
        }

        // Mises à jour : version installée, ABI du téléphone, ouverture de l'installateur Android.
        MethodChannel(messenger, "youplay/update").setMethodCallHandler { call, result ->
            when (call.method) {
                "info" -> {
                    val info = packageManager.getPackageInfo(packageName, 0)
                    val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
                    result.success(mapOf(
                        "versionCode" to code,
                        "versionName" to info.versionName,
                        "abis" to Build.SUPPORTED_ABIS.toList(),
                        "packageName" to packageName,
                        "android" to Build.VERSION.RELEASE,
                        "sdk" to Build.VERSION.SDK_INT,
                        "device" to "${Build.MANUFACTURER} ${Build.MODEL}",
                    ))
                }
                "install" -> {
                    val file = File(call.argument<String>("path")!!)
                    val uri = FileProvider.getUriForFile(this, "$packageName.updates", file)
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(intent)
                    result.success(null)
                }
                else -> result.notImplemented()
            }
        }

        // Avis : appli mail pré-remplie, ou page web (ticket GitHub pré-rempli).
        MethodChannel(messenger, "youplay/feedback").setMethodCallHandler { call, result ->
            when (call.method) {
                "email" -> {
                    val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
                        putExtra(Intent.EXTRA_EMAIL, arrayOf(call.argument<String>("to")!!))
                        putExtra(Intent.EXTRA_SUBJECT, call.argument<String>("subject"))
                        putExtra(Intent.EXTRA_TEXT, call.argument<String>("body"))
                    }
                    result.success(launch(intent))
                }
                "open" -> result.success(launch(Intent(Intent.ACTION_VIEW, Uri.parse(call.argument<String>("url")!!))))
                else -> result.notImplemented()
            }
        }

        // Écran allumé tant qu'on lit les paroles en plein écran.
        MethodChannel(messenger, "youplay/screen").setMethodCallHandler { call, result ->
            when (call.method) {
                "keepOn" -> {
                    if (call.argument<Boolean>("on") == true) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                    result.success(null)
                }
                else -> result.notImplemented()
            }
        }

        // Appel en cours (sonnerie, GSM, VoIP) : sert à reprendre la musique à la fin d'un appel sur MIUI.
        MethodChannel(messenger, "youplay/audio").setMethodCallHandler { call, result ->
            when (call.method) {
                "inCall" -> {
                    val am = getSystemService(AUDIO_SERVICE) as AudioManager
                    result.success(am.mode != AudioManager.MODE_NORMAL)
                }
                else -> result.notImplemented()
            }
        }
    }

    /**
     * Sortie audio affichée dans le lecteur : écouteurs/enceinte Bluetooth, casque filaire ou USB,
     * sinon le haut-parleur du téléphone. Prévient Flutter à chaque branchement/débranchement.
     */
    private fun registerOutput(messenger: io.flutter.plugin.common.BinaryMessenger) {
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        val channel = MethodChannel(messenger, "youplay/output")
        channel.setMethodCallHandler { call, result ->
            if (call.method == "current") result.success(currentOutput(am)) else result.notImplemented()
        }
        outputChannel = channel
        outputCallback?.let { am.unregisterAudioDeviceCallback(it) }
        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = notifyOutput(am)
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = notifyOutput(am)
        }
        am.registerAudioDeviceCallback(cb, android.os.Handler(mainLooper))
        outputCallback = cb
    }

    private fun notifyOutput(am: AudioManager) {
        outputChannel?.invokeMethod("changed", currentOutput(am))
    }

    private fun currentOutput(am: AudioManager): Map<String, Any?> {
        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        fun kind(d: AudioDeviceInfo): String? = when (d.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_HEARING_AID -> "bluetooth"
            AudioDeviceInfo.TYPE_USB_HEADSET -> "usb"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired"
            else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                (d.type == AudioDeviceInfo.TYPE_BLE_HEADSET || d.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
            ) "bluetooth" else null
        }
        // Le média part sur le Bluetooth en priorité, puis USB, puis la prise jack.
        val order = listOf("bluetooth", "usb", "wired")
        val best = outputs.mapNotNull { d -> kind(d)?.let { it to d } }.minByOrNull { order.indexOf(it.first) }
            ?: return mapOf("kind" to "phone", "name" to null)
        val name = best.second.productName?.toString()?.trim()
        // Pour une prise jack, productName vaut souvent le modèle du téléphone : inutile.
        val useful = name?.takeIf { it.isNotEmpty() && best.first == "bluetooth" && !it.equals(Build.MODEL, ignoreCase = true) }
        return mapOf("kind" to best.first, "name" to useful)
    }

    override fun onDestroy() {
        outputCallback?.let { (getSystemService(AUDIO_SERVICE) as AudioManager).unregisterAudioDeviceCallback(it) }
        outputCallback = null
        super.onDestroy()
    }

    /** false si aucune appli ne sait ouvrir l'intent (pas d'appli mail, pas de navigateur). */
    private fun launch(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: android.content.ActivityNotFoundException) {
        false
    }

    @Deprecated("Résultats des sélecteurs de fichiers et de la confirmation de suppression Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (!transfer.onActivityResult(requestCode, resultCode, data)) {
            @Suppress("DEPRECATION")
            super.onActivityResult(requestCode, resultCode, data)
        }
    }
}

/** Signale un fichier à la médiathèque Android (apps musique, explorateur). */
object MediaStoreScan {
    fun scan(context: android.content.Context, path: String) {
        val mime = if (path.endsWith(".png")) "image/png" else "audio/mp4"
        MediaScannerConnection.scanFile(context.applicationContext, arrayOf(path), arrayOf(mime), null)
    }
}
