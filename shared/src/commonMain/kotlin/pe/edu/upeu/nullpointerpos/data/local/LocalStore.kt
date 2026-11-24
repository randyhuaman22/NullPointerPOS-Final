// Autor: Randy Huaman

package pe.edu.upeu.nullpointerpos.data.local
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import pe.edu.upeu.nullpointerpos.platform.Preferencias
import pe.edu.upeu.nullpointerpos.domain.model.*
import kotlin.time.Clock

class LocalStore(private val prefs: Preferencias) {
    private val json = Json { ignoreUnknownKeys = true }

    companion object {
        const val SNAPSHOT_VERSION = 2
        /** Una sesión offline no debe permanecer habilitada indefinidamente. */
        const val MAX_OFFLINE_SESSION_MS = 24L * 60L * 60L * 1000L
        /** La información se puede consultar después, pero se marca como antigua. */
        const val MAX_CACHE_AGE_MS = 12L * 60L * 60L * 1000L
    }

    private fun ahoraEpochMs(): Long = Clock.System.now().toEpochMilliseconds()
    var servidor: String
        get() {
            val guardado = prefs.leer("servidor")?.trim()
            // Las IP de una red Wi‑Fi pueden cambiar. Solo migramos direcciones
            // históricas que pertenecían a esta instalación; una dirección
            // escrita manualmente (incluido localhost para adb reverse) se
            // respeta tal como la configuró el usuario.
            val obsoletos = setOf(
                "http://10.40.79.37:8080",
                "http://10.40.30.212:8080",
                "http://10.40.31.185:8080",
                "http://192.168.1.6:8080"
            )
            return if (guardado.isNullOrBlank() || guardado in obsoletos) {
                pe.edu.upeu.nullpointerpos.platform.servidorInicial()
            } else guardado
        }
        set(value) { prefs.guardar("servidor", value) }
    var modoOscuro: Boolean
        get() = prefs.leer("modo_oscuro") == "true"
        set(value) { prefs.guardar("modo_oscuro", value.toString()) }
    fun emisiones(usuario: String): List<pe.edu.upeu.nullpointerpos.data.remote.dto.SolicitudEmitirComprobante> =
        json.decodeFromString(prefs.leer("emisiones:$servidor:$usuario") ?: "[]")
    fun guardarEmisiones(usuario: String, datos: List<pe.edu.upeu.nullpointerpos.data.remote.dto.SolicitudEmitirComprobante>) =
        prefs.guardar("emisiones:$servidor:$usuario", json.encodeToString(datos))

    private fun key(usuario: String) = "borradores:$servidor:$usuario"
    fun borradores(usuario: String): List<Borrador> = runCatching {
        json.decodeFromString<List<Borrador>>(prefs.leer(key(usuario)) ?: "[]")
    }.getOrDefault(emptyList())
    fun guardar(usuario: String, datos: List<Borrador>) = prefs.guardar(key(usuario), json.encodeToString(datos))

    fun ultimaSesion(): Sesion? = runCatching {
        prefs.leer("sesion:$servidor")?.let { json.decodeFromString<Sesion>(it) }
    }.getOrNull()
    fun guardarUltimaSesion(sesion: Sesion?, huellaPin: String? = null) {
        if (sesion == null) {
            prefs.guardar("sesion:$servidor", "")
            prefs.guardar("pinhash:$servidor", "")
            prefs.guardar("sesion_guardada:$servidor", "")
        } else {
            prefs.guardar("sesion:$servidor", json.encodeToString(sesion))
            if (huellaPin != null) prefs.guardar("pinhash:$servidor", huellaPin)
            prefs.guardar("sesion_guardada:$servidor", ahoraEpochMs().toString())
        }
    }
    fun verificarPinOffline(codigo: String, pin: String): Boolean {
        val esperado = prefs.leer("pinhash:$servidor") ?: return false
        return esperado.isNotBlank() && esperado == huellaOffline(codigo, pin)
    }

    fun sesionOfflineVigente(codigo: String, pin: String, ahora: Long = ahoraEpochMs()): Boolean {
        val sesion = ultimaSesion() ?: return false
        val guardada = prefs.leer("sesion_guardada:$servidor")?.toLongOrNull() ?: return false
        val edad = ahora - guardada
        return sesion.usuario.codigoTrabajador.equals(codigo.trim(), ignoreCase = true) &&
            edad in 0..MAX_OFFLINE_SESSION_MS && verificarPinOffline(codigo, pin)
    }
    fun huellaOffline(codigo: String, pin: String): String {
        val raw = "${codigo.trim().uppercase()}|${pin.trim()}|wendys-offline"
        var h1 = 0x811c9dc5.toInt()
        var h2 = 0x1a2b3c4d
        for (ch in raw) {
            h1 = (h1 xor ch.code) * 0x01000193
            h2 = h2 * 31 + ch.code
        }
        return "$h1:$h2:${raw.length}"
    }

    fun cache(usuario: String): SnapshotOffline = runCatching {
        prefs.leer("cache:$servidor:$usuario")?.let { json.decodeFromString<SnapshotOffline>(it) }
    }.getOrNull() ?: SnapshotOffline()

    fun cacheAntiguedadMs(usuario: String, ahora: Long = ahoraEpochMs()): Long? {
        val guardado = cache(usuario).guardadoEnEpochMs
        if (guardado <= 0L) return null
        return (ahora - guardado).coerceAtLeast(0L)
    }

    fun cacheEstaDesactualizada(usuario: String, ahora: Long = ahoraEpochMs()): Boolean =
        cacheAntiguedadMs(usuario, ahora)?.let { it > MAX_CACHE_AGE_MS } ?: true

    fun guardarCache(usuario: String, snapshot: SnapshotOffline) {
        prefs.guardar(
            "cache:$servidor:$usuario",
            json.encodeToString(snapshot.copy(version = SNAPSHOT_VERSION, guardadoEnEpochMs = ahoraEpochMs()))
        )
    }

    fun colaSync(usuario: String): List<AccionPendienteSync> = runCatching {
        json.decodeFromString<List<AccionPendienteSync>>(prefs.leer("colasync:$servidor:$usuario") ?: "[]")
    }.getOrDefault(emptyList())
    fun guardarColaSync(usuario: String, cola: List<AccionPendienteSync>) {
        val ahora = ahoraEpochMs()
        val normalizada = cola.map {
            if (it.creadaEnEpochMs > 0L) it else it.copy(creadaEnEpochMs = ahora)
        }
        prefs.guardar("colasync:$servidor:$usuario", json.encodeToString(normalizada))
    }
}
