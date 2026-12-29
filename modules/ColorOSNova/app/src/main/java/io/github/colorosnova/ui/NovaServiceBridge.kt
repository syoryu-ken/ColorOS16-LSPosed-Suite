package io.github.colorosnova.ui

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Handler
import android.os.Looper
import io.github.colorosnova.core.NovaScopes
import io.github.colorosnova.model.dualwall.DualWallPrefKeys
import io.github.colorosnova.model.dualwall.SlotConfig
import io.github.colorosnova.model.dualwall.SlotType
import io.github.colorosnova.model.dualwall.WallpaperSlot
import io.github.colorosnova.model.edgeaura.EdgeAuraConfig
import io.github.colorosnova.model.edgeaura.EdgeAuraPrefKeys
import io.github.colorosnova.model.glassdock.GlassConfig
import io.github.colorosnova.model.glassdock.GlassConfigPrefs
import io.github.colorosnova.model.glassdock.GlassDockPrefKeys
import io.github.colorosnova.model.liquidnav.LiquidNavConfig
import io.github.colorosnova.model.liquidnav.LiquidNavPrefKeys
import io.github.colorosnova.model.lockzen.ConfigMapper
import io.github.colorosnova.model.lockzen.LockZenConfig
import io.github.colorosnova.model.lockzen.LockZenPrefKeys
import io.github.colorosnova.model.pulsebar.PulseBarConfig
import io.github.colorosnova.model.pulsebar.PulseBarPrefKeys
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
 * Unified LSPosed API 102 XposedService bridge for all 6 ColorOSNova subsystems.
 */
object NovaServiceBridge {

    private const val MAX_IMAGE_EDGE = 2880

    data class ConnectionState(
        val bound: Boolean = false,
        val frameworkName: String = "",
        val frameworkVersion: String = "",
        val apiVersion: Int = 0,
        val hasSystemScope: Boolean = false,
        val hasSystemUiScope: Boolean = false,
        val hasLauncherScope: Boolean = false,
        val scopeList: List<String> = emptyList()
    ) {
        val allScopesGranted: Boolean
            get() = bound && hasSystemScope && hasSystemUiScope && hasLauncherScope

        val grantedScopeCount: Int
            get() = (if (hasSystemScope) 1 else 0) +
                (if (hasSystemUiScope) 1 else 0) +
                (if (hasLauncherScope) 1 else 0)
    }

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

    fun isRemoteConnected(): Boolean = xposedService != null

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
                hasSystemScope = scopes.contains(NovaScopes.SCOPE_SYSTEM) || scopes.contains("android"),
                hasSystemUiScope = scopes.contains(NovaScopes.SCOPE_SYSTEMUI),
                hasLauncherScope = scopes.contains(NovaScopes.SCOPE_LAUNCHER),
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

    fun requestAllScopes(
        onApproved: (List<String>) -> Unit,
        onFailed: (String) -> Unit
    ) {
        val service = xposedService
        if (service == null) {
            onFailed("LSPosed 服务未连接，请先在 LSPosed 管理器中启用「星辰美学」模块")
            return
        }
        try {
            service.requestScope(
                NovaScopes.ALL_SCOPES,
                object : XposedService.OnScopeEventListener {
                    override fun onScopeRequestApproved(approved: MutableList<String>) {
                        refreshConnectionState()
                        mainHandler.post { onApproved(approved.toList()) }
                    }

                    override fun onScopeRequestFailed(message: String) {
                        mainHandler.post { onFailed(message) }
                    }
                }
            )
        } catch (t: Throwable) {
            onFailed(t.message ?: "请求作用域失败")
        }
    }

    fun getPrefs(group: String): SharedPreferences? {
        val service = xposedService
        if (service != null) {
            try {
                return service.getRemotePreferences(group)
            } catch (_: Throwable) {
            }
        }
        return appContext?.getSharedPreferences("fallback_$group", Context.MODE_PRIVATE)
    }

    // -------------------------------------------------------------------------
    // 1. DualWall (明暗双壁纸)
    // -------------------------------------------------------------------------

    fun getDualWallBool(key: String, defaultValue: Boolean): Boolean =
        getPrefs(DualWallPrefKeys.PREF_GROUP)?.getBoolean(key, defaultValue) ?: defaultValue

    fun setDualWallBool(key: String, value: Boolean): Boolean {
        val prefs = getPrefs(DualWallPrefKeys.PREF_GROUP) ?: return false
        return prefs.edit().putBoolean(key, value).commit()
    }

    fun readDualWallSlot(slot: WallpaperSlot): SlotConfig {
        val prefs = getPrefs(DualWallPrefKeys.PREF_GROUP) ?: return SlotConfig.EMPTY
        return SlotConfig(
            type = SlotType.fromKey(prefs.getString(DualWallPrefKeys.slotTypeKey(slot), "none")),
            version = prefs.getLong(DualWallPrefKeys.slotVersionKey(slot), 0L),
            component = prefs.getString(DualWallPrefKeys.slotComponentKey(slot), "") ?: "",
            label = prefs.getString(DualWallPrefKeys.slotLabelKey(slot), "") ?: "",
            sha256 = prefs.getString(DualWallPrefKeys.slotShaKey(slot), "") ?: ""
        )
    }

    fun dualWallPreviewDir(context: Context): File =
        File(context.filesDir, "nova_wall_previews").apply { mkdirs() }

    fun localDualWallPreviewFile(context: Context, slot: WallpaperSlot): File =
        File(dualWallPreviewDir(context), slot.remoteFileName)

    fun saveDualWallStaticImage(context: Context, slot: WallpaperSlot, uri: Uri): Result<SlotConfig> {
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

            service.openRemoteFile(slot.remoteFileName).use { pfd ->
                FileOutputStream(pfd.fileDescriptor).use { fos ->
                    fos.channel.truncate(0L)
                    fos.write(bytes)
                    fos.flush()
                    fos.fd.sync()
                }
            }

            localDualWallPreviewFile(context, slot).writeBytes(bytes)

            val now = System.currentTimeMillis()
            val cfg = SlotConfig(
                type = SlotType.STATIC_REMOTE,
                version = now,
                component = "",
                label = "模块相册选图",
                sha256 = sha
            )

            val prefs = service.getRemotePreferences(DualWallPrefKeys.PREF_GROUP)
            prefs.edit()
                .putString(DualWallPrefKeys.slotTypeKey(slot), cfg.type.key)
                .putString(DualWallPrefKeys.slotComponentKey(slot), "")
                .putString(DualWallPrefKeys.slotLabelKey(slot), cfg.label)
                .putString(DualWallPrefKeys.slotShaKey(slot), cfg.sha256)
                .putLong(DualWallPrefKeys.slotVersionKey(slot), cfg.version)
                .commit()

            cfg
        }
    }

    fun saveDualWallLiveWallpaper(
        context: Context,
        slot: WallpaperSlot,
        componentName: String,
        displayLabel: String
    ): Result<SlotConfig> {
        val service = xposedService
            ?: return Result.failure(IllegalStateException("未连接到 LSPosed 服务，请先启用模块并重启"))

        return runCatching {
            runCatching { service.deleteRemoteFile(slot.remoteFileName) }
            localDualWallPreviewFile(context, slot).delete()

            val now = System.currentTimeMillis()
            val cfg = SlotConfig(
                type = SlotType.LIVE,
                version = now,
                component = componentName,
                label = displayLabel
            )
            val prefs = service.getRemotePreferences(DualWallPrefKeys.PREF_GROUP)
            prefs.edit()
                .putString(DualWallPrefKeys.slotTypeKey(slot), cfg.type.key)
                .putString(DualWallPrefKeys.slotComponentKey(slot), cfg.component)
                .putString(DualWallPrefKeys.slotLabelKey(slot), cfg.label)
                .putString(DualWallPrefKeys.slotShaKey(slot), "")
                .putLong(DualWallPrefKeys.slotVersionKey(slot), cfg.version)
                .commit()
            cfg
        }
    }

    fun clearDualWallSlot(context: Context, slot: WallpaperSlot): Result<Unit> {
        val service = xposedService
            ?: return Result.failure(IllegalStateException("未连接到 LSPosed 服务"))

        return runCatching {
            runCatching { service.deleteRemoteFile(slot.remoteFileName) }
            localDualWallPreviewFile(context, slot).delete()
            NovaRootBridge.capturedPreviewFile(context, slot).delete()

            val prefs = service.getRemotePreferences(DualWallPrefKeys.PREF_GROUP)
            val nextSeq = nextMonotonicSeq(prefs, DualWallPrefKeys.CMD_SEQ)
            val nextVer = maxOf(prefs.getLong(DualWallPrefKeys.slotVersionKey(slot), 0L) + 1L, nextSeq)
            prefs.edit()
                .putString(DualWallPrefKeys.slotTypeKey(slot), SlotType.NONE.key)
                .putString(DualWallPrefKeys.slotComponentKey(slot), "")
                .putString(DualWallPrefKeys.slotLabelKey(slot), "")
                .putString(DualWallPrefKeys.slotShaKey(slot), "")
                .putLong(DualWallPrefKeys.slotVersionKey(slot), nextVer)
                .putString(DualWallPrefKeys.CMD_ACTION, DualWallPrefKeys.ACTION_CLEAR_SLOT)
                .putString(DualWallPrefKeys.CMD_SLOT, slot.key)
                .putLong(DualWallPrefKeys.CMD_SEQ, nextSeq)
                .commit()
        }
    }

    fun sendDualWallCommand(action: String, slotKey: String = ""): Boolean {
        val service = xposedService ?: return false
        return try {
            val prefs = service.getRemotePreferences(DualWallPrefKeys.PREF_GROUP)
            val nextSeq = nextMonotonicSeq(prefs, DualWallPrefKeys.CMD_SEQ)
            prefs.edit()
                .putString(DualWallPrefKeys.CMD_ACTION, action)
                .putString(DualWallPrefKeys.CMD_SLOT, slotKey)
                .putLong(DualWallPrefKeys.CMD_SEQ, nextSeq)
                .commit()
        } catch (_: Throwable) {
            false
        }
    }

    // -------------------------------------------------------------------------
    // 2. PulseBar (灵动状态栏)
    // -------------------------------------------------------------------------

    fun loadPulseBarConfig(): PulseBarConfig =
        PulseBarConfig.fromPreferences(getPrefs(PulseBarPrefKeys.PREF_GROUP))

    fun savePulseBarConfig(config: PulseBarConfig): Boolean {
        val prefs = getPrefs(PulseBarPrefKeys.PREF_GROUP) ?: return false
        return config.writeToEditor(prefs.edit()).commit()
    }

    // -------------------------------------------------------------------------
    // 3. EdgeAura (曲面极光)
    // -------------------------------------------------------------------------

    fun loadEdgeAuraConfig(): EdgeAuraConfig =
        EdgeAuraPrefKeys.readConfig(getPrefs(EdgeAuraPrefKeys.PREF_GROUP))

    fun saveEdgeAuraConfig(config: EdgeAuraConfig): Boolean {
        val prefs = getPrefs(EdgeAuraPrefKeys.PREF_GROUP) ?: return false
        return EdgeAuraPrefKeys.writeConfig(prefs.edit(), config).commit()
    }

    fun triggerEdgeAuraTest(testType: String): Boolean {
        val service = xposedService ?: return false
        return try {
            val prefs = service.getRemotePreferences(EdgeAuraPrefKeys.PREF_GROUP)
            val nextSeq = nextMonotonicSeq(prefs, EdgeAuraPrefKeys.CMD_TEST_SEQ)
            prefs.edit()
                .putString(EdgeAuraPrefKeys.CMD_TEST_TYPE, testType)
                .putLong(EdgeAuraPrefKeys.CMD_TEST_SEQ, nextSeq)
                .commit()
        } catch (_: Throwable) {
            false
        }
    }

    private fun nextMonotonicSeq(prefs: SharedPreferences, key: String): Long {
        val prev = prefs.getLong(key, 0L)
        return maxOf(prev + 1L, System.currentTimeMillis())
    }

    // -------------------------------------------------------------------------
    // 4. GlassDock (毛玻璃美学)
    // -------------------------------------------------------------------------

    fun loadGlassDockConfig(): GlassConfig =
        GlassConfigPrefs.readFrom(getPrefs(GlassDockPrefKeys.PREF_GROUP))

    fun saveGlassDockConfig(config: GlassConfig): Boolean =
        GlassConfigPrefs.writeTo(getPrefs(GlassDockPrefKeys.PREF_GROUP), config)

    // -------------------------------------------------------------------------
    // 5. LiquidNav (灵动小白条)
    // -------------------------------------------------------------------------

    fun loadLiquidNavConfig(): LiquidNavConfig =
        LiquidNavConfig.fromPreferences(getPrefs(LiquidNavPrefKeys.PREF_GROUP))

    fun saveLiquidNavConfig(config: LiquidNavConfig): Boolean {
        val prefs = getPrefs(LiquidNavPrefKeys.PREF_GROUP) ?: return false
        return config.writeToEditor(prefs.edit()).commit()
    }

    // -------------------------------------------------------------------------
    // 6. LockZen (禅意锁屏)
    // -------------------------------------------------------------------------

    fun loadLockZenConfig(): LockZenConfig =
        ConfigMapper.fromPreferences(getPrefs(LockZenPrefKeys.PREF_GROUP))

    fun saveLockZenConfig(config: LockZenConfig): Boolean {
        val prefs = getPrefs(LockZenPrefKeys.PREF_GROUP) ?: return false
        return ConfigMapper.writeToPreferences(prefs, config)
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
