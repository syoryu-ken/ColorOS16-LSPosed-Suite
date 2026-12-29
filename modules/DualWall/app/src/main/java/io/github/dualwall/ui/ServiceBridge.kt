package io.github.dualwall.ui

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Handler
import android.os.Looper
import io.github.dualwall.model.PrefKeys
import io.github.dualwall.model.SlotConfig
import io.github.dualwall.model.SlotType
import io.github.dualwall.model.WallpaperSlot
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Manages the LSPosed API 102 XposedService connection, RemotePreferences, and RemoteFiles.
 */
object ServiceBridge {

    private const val MAX_IMAGE_EDGE = 2880
    private const val LOCAL_FALLBACK_PREFS = "dualwall_local_fallback"

    data class ConnectionState(
        val bound: Boolean = false,
        val frameworkName: String = "",
        val frameworkVersion: String = "",
        val apiVersion: Int = 0,
        val hasSystemScope: Boolean = false,
        val scopeList: List<String> = emptyList()
    )

    interface Listener {
        fun onConnectionChanged(state: ConnectionState)
    }

    private val initialized = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<Listener>()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var xposedService: XposedService? = null

    @Volatile
    var connectionState: ConnectionState = ConnectionState()
        private set

    fun init(context: Context) {
        if (!initialized.compareAndSet(false, true)) return
        appContext = context.applicationContext
        XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
            override fun onServiceBind(service: XposedService) {
                xposedService = service
                refreshConnectionState()
            }

            override fun onServiceDied(service: XposedService) {
                if (xposedService === service) {
                    xposedService = null
                }
                updateState(ConnectionState(bound = false))
            }
        })
    }

    fun addListener(listener: Listener) {
        listeners.add(listener)
        listener.onConnectionChanged(connectionState)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun refreshConnectionState() {
        val service = xposedService
        if (service == null) {
            updateState(ConnectionState(bound = false))
            return
        }
        val state = try {
            val scopes = service.scope
            ConnectionState(
                bound = true,
                frameworkName = service.frameworkName,
                frameworkVersion = service.frameworkVersion,
                apiVersion = service.apiVersion,
                hasSystemScope = scopes.contains("system") || scopes.contains("android"),
                scopeList = scopes
            )
        } catch (_: Throwable) {
            ConnectionState(bound = false)
        }
        updateState(state)
    }

    private fun updateState(newState: ConnectionState) {
        connectionState = newState
        mainHandler.post {
            listeners.forEach { it.onConnectionChanged(newState) }
        }
    }

    fun requestSystemScope(onApproved: () -> Unit, onFailed: (String) -> Unit) {
        val service = xposedService
        if (service == null) {
            onFailed("LSPosed 服务未连接，请先在 LSPosed 管理器中启用模块")
            return
        }
        try {
            service.requestScope(listOf("system"), object : XposedService.OnScopeEventListener {
                override fun onScopeRequestApproved(approved: MutableList<String>) {
                    refreshConnectionState()
                    mainHandler.post(onApproved)
                }

                override fun onScopeRequestFailed(message: String) {
                    mainHandler.post { onFailed(message) }
                }
            })
        } catch (t: Throwable) {
            onFailed(t.message ?: "请求作用域失败")
        }
    }

    fun getPrefs(): SharedPreferences? {
        val service = xposedService
        if (service != null) {
            try {
                return service.getRemotePreferences(PrefKeys.PREF_GROUP)
            } catch (_: Throwable) {
                // fallback below
            }
        }
        return appContext?.getSharedPreferences(LOCAL_FALLBACK_PREFS, Context.MODE_PRIVATE)
    }

    fun isRemoteConnected(): Boolean = xposedService != null

    fun getBool(key: String, defaultValue: Boolean): Boolean =
        getPrefs()?.getBoolean(key, defaultValue) ?: defaultValue

    fun setBool(key: String, value: Boolean): Boolean {
        val prefs = getPrefs() ?: return false
        return prefs.edit().putBoolean(key, value).commit()
    }

    fun readRemoteSlotConfig(slot: WallpaperSlot): SlotConfig {
        val prefs = getPrefs() ?: return SlotConfig.EMPTY
        return SlotConfig(
            type = SlotType.fromKey(prefs.getString(PrefKeys.slotTypeKey(slot), "none")),
            version = prefs.getLong(PrefKeys.slotVersionKey(slot), 0L),
            component = prefs.getString(PrefKeys.slotComponentKey(slot), "") ?: "",
            label = prefs.getString(PrefKeys.slotLabelKey(slot), "") ?: "",
            sha256 = prefs.getString(PrefKeys.slotShaKey(slot), "") ?: ""
        )
    }

    fun previewDir(context: Context): File =
        File(context.filesDir, "previews").apply { mkdirs() }

    fun localPreviewFile(context: Context, slot: WallpaperSlot): File =
        File(previewDir(context), slot.remoteFileName)

    /**
     * Decodes a user-selected photo URI, scales cleanly to at most 2880px long edge,
     * writes to LSPosed RemoteFile (with truncate(0)) + local preview cache, and updates RemotePreferences.
     * Must be called on a background IO thread.
     */
    fun saveStaticImage(context: Context, slot: WallpaperSlot, uri: Uri): Result<SlotConfig> {
        val service = xposedService
            ?: return Result.failure(IllegalStateException("未连接到 LSPosed 服务，请先启用模块并重启"))

        return runCatching {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val longest = max(w, h)
                if (longest > MAX_IMAGE_EDGE) {
                    val scale = MAX_IMAGE_EDGE.toFloat() / longest.toFloat()
                    decoder.setTargetSize(
                        max(1, (w * scale).roundToInt()),
                        max(1, (h * scale).roundToInt())
                    )
                }
            }

            val baos = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, baos)
            bitmap.recycle()
            val bytes = baos.toByteArray()
            val sha = sha256Hex(bytes)

            // Write to LSPosed RemoteFile cleanly (truncate existing trailing data!)
            service.openRemoteFile(slot.remoteFileName).use { pfd ->
                FileOutputStream(pfd.fileDescriptor).use { fos ->
                    fos.channel.truncate(0L)
                    fos.write(bytes)
                    fos.flush()
                    fos.fd.sync()
                }
            }

            // Save local preview copy for instant UI rendering
            localPreviewFile(context, slot).writeBytes(bytes)

            val now = System.currentTimeMillis()
            val cfg = SlotConfig(
                type = SlotType.STATIC_REMOTE,
                version = now,
                component = "",
                label = "模块相册选图",
                sha256 = sha
            )

            val prefs = service.getRemotePreferences(PrefKeys.PREF_GROUP)
            prefs.edit()
                .putString(PrefKeys.slotTypeKey(slot), cfg.type.key)
                .putString(PrefKeys.slotComponentKey(slot), "")
                .putString(PrefKeys.slotLabelKey(slot), cfg.label)
                .putString(PrefKeys.slotShaKey(slot), cfg.sha256)
                .putLong(PrefKeys.slotVersionKey(slot), cfg.version)
                .commit()

            cfg
        }
    }

    /**
     * Binds an installed live wallpaper service (including ColorOS live/dynamic wallpapers) to a slot.
     */
    fun saveLiveWallpaper(
        context: Context,
        slot: WallpaperSlot,
        componentName: String,
        displayLabel: String
    ): Result<SlotConfig> {
        val service = xposedService
            ?: return Result.failure(IllegalStateException("未连接到 LSPosed 服务，请先启用模块并重启"))

        return runCatching {
            runCatching { service.deleteRemoteFile(slot.remoteFileName) }
            localPreviewFile(context, slot).delete()

            val now = System.currentTimeMillis()
            val cfg = SlotConfig(
                type = SlotType.LIVE,
                version = now,
                component = componentName,
                label = displayLabel
            )
            val prefs = service.getRemotePreferences(PrefKeys.PREF_GROUP)
            prefs.edit()
                .putString(PrefKeys.slotTypeKey(slot), cfg.type.key)
                .putString(PrefKeys.slotComponentKey(slot), cfg.component)
                .putString(PrefKeys.slotLabelKey(slot), cfg.label)
                .putString(PrefKeys.slotShaKey(slot), "")
                .putLong(PrefKeys.slotVersionKey(slot), cfg.version)
                .commit()
            cfg
        }
    }

    /**
     * Clears a slot in both RemotePreferences/RemoteFiles and tells system_server to remove any auto-captured snapshot.
     */
    fun clearSlot(context: Context, slot: WallpaperSlot): Result<Unit> {
        val service = xposedService
            ?: return Result.failure(IllegalStateException("未连接到 LSPosed 服务"))

        return runCatching {
            runCatching { service.deleteRemoteFile(slot.remoteFileName) }
            localPreviewFile(context, slot).delete()
            RootBridge.capturedPreviewFile(context, slot).delete()

            val now = System.currentTimeMillis()
            val prefs = service.getRemotePreferences(PrefKeys.PREF_GROUP)
            prefs.edit()
                .putString(PrefKeys.slotTypeKey(slot), SlotType.NONE.key)
                .putString(PrefKeys.slotComponentKey(slot), "")
                .putString(PrefKeys.slotLabelKey(slot), "")
                .putString(PrefKeys.slotShaKey(slot), "")
                .putLong(PrefKeys.slotVersionKey(slot), now)
                .putString(PrefKeys.CMD_ACTION, PrefKeys.ACTION_CLEAR_SLOT)
                .putString(PrefKeys.CMD_SLOT, slot.key)
                .putLong(PrefKeys.CMD_SEQ, now)
                .commit()
        }
    }

    fun sendCommand(action: String, slotKey: String = ""): Boolean {
        val service = xposedService ?: return false
        return try {
            val prefs = service.getRemotePreferences(PrefKeys.PREF_GROUP)
            prefs.edit()
                .putString(PrefKeys.CMD_ACTION, action)
                .putString(PrefKeys.CMD_SLOT, slotKey)
                .putLong(PrefKeys.CMD_SEQ, System.currentTimeMillis())
                .commit()
        } catch (_: Throwable) {
            false
        }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
