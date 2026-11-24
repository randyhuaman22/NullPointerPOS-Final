// Autor: Randy Huaman (Actualizado con API Gateway completa para Sprints 1, 2 y 3)

package pe.edu.upeu.nullpointerpos.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.serialization.json.*
import pe.edu.upeu.nullpointerpos.data.local.LocalStore
import pe.edu.upeu.nullpointerpos.data.remote.dto.*
import pe.edu.upeu.nullpointerpos.domain.model.*
import pe.edu.upeu.nullpointerpos.domain.repository.FalloApi

class PosApi(val client: HttpClient, private val store: LocalStore, private val session: SessionContext) {
    fun url(path: String) = store.servidor.trimEnd('/') + "/api/v1/" + path

    private suspend fun call(
        path: String,
        method: HttpMethod = HttpMethod.Get,
        payload: Any? = null,
        auth: Boolean = true,
        accept: ContentType = ContentType.Application.Json
    ): HttpResponse {
        val response = client.request(url(path)) {
            this.method = method
            if (accept == ContentType.Application.Json) {
                contentType(ContentType.Application.Json)
            }
            accept(accept)
            if (auth) session.token?.let { bearerAuth(it) }
            when (payload) {
                is LoginRequest -> setBody(payload)
                is CrearPedidoRequest -> setBody(payload)
                is SincronizarPedidoOfflineRequest -> setBody(payload)
                is EditarPedidoRequest -> setBody(payload)
                is TrasladoRequest -> setBody(payload)
                is CrearUsuarioRequest -> setBody(payload)
                is DisponibilidadProductoRequest -> setBody(payload)
                is AperturaCajaRequest -> setBody(payload)
                is CobroEfectivoRequest -> setBody(payload)
                is CobroDigitalRequest -> setBody(payload)
                is CobroMixtoRequest -> setBody(payload)
                is CierreCajaRequest -> setBody(payload)
                is ClienteDto -> setBody(payload)
                is TicketWhatsAppRequest -> setBody(payload)
                is DescuentoPedidoRequest -> setBody(payload)
                is AnularPedidoRequest -> setBody(payload)
                is CrearInsumoRequest -> setBody(payload)
                is CompraRequest -> setBody(payload)
                is MermaRequest -> setBody(payload)
                is SolicitudSimularTarjeta -> setBody(payload)
                is SolicitudEmitirComprobante -> setBody(payload)
                null -> Unit
                else -> setBody(payload)
            }
        }
        if (!response.status.isSuccess()) {
            val message = runCatching {
                val body = Json.parseToJsonElement(response.bodyAsText()).jsonObject
                listOf("mensaje", "message", "detail", "error", "title")
                    .asSequence()
                    .mapNotNull { key -> body[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } }
                    .firstOrNull()
            }.getOrNull()
            throw FalloApi(response.status.value, message ?: "No se pudo completar la operación (HTTP ${response.status.value}).")
        }
        return response
    }

    // --- SPRINT 1 ---
    suspend fun login(codigo: String, pin: String): LoginResponse =
        call("autenticacion/iniciar-sesion", HttpMethod.Post, LoginRequest(codigo, pin), false).body()

    suspend fun mesas(): List<Mesa> = call("mesas").body()
    suspend fun categorias(): List<Categoria> = call("menu/categorias").body()
    suspend fun productos(): List<ProductoDto> = call("menu/productos?soloDisponibles=true").body()
    suspend fun todosProductos(): List<ProductoDto> = call("menu/productos?soloDisponibles=false").body()
    suspend fun crear(b: CrearPedidoRequest): PedidoDto = call("pedidos", HttpMethod.Post, b).body()
    suspend fun sincronizarPedidoOffline(b: SincronizarPedidoOfflineRequest): PedidoDto =
        call("pedidos/sincronizar", HttpMethod.Post, b).body()
    suspend fun pedido(id: Long): PedidoDto = call("pedidos/$id").body()
    suspend fun pedidosActivosSalon(): List<PedidoDto> = call("pedidos/salon-activos").body()
    suspend fun pendientesCobro(): List<PedidoDto> = call("pedidos/pendientes-cobro").body()
    suspend fun pedidoPendienteCobro(idPedido: Long): PedidoDto = call("pedidos/pendientes-cobro/$idPedido").body()
    suspend fun editar(id: Long, b: EditarPedidoRequest): PedidoDto = call("pedidos/$id/detalles", HttpMethod.Put, b).body()
    suspend fun enviar(id: Long): EnvioResponse = call("pedidos/$id/enviar-cocina", HttpMethod.Post).body()
    suspend fun trasladar(b: TrasladoRequest) { call("mesas/trasladar", HttpMethod.Put, b) }
    suspend fun usuarios(): List<Cuenta> = call("administracion/usuarios").body()
    suspend fun crearUsuario(b: CrearUsuarioRequest) { call("administracion/usuarios", HttpMethod.Post, b) }
    suspend fun activar(id: Long, activo: Boolean) {
        call("administracion/usuarios/$id/" + if (activo) "activar" else "desactivar", HttpMethod.Patch)
    }
    suspend fun eliminarUsuario(id: Long) {
        // El backend conserva auditoría y relaciones: DELETE significa baja lógica.
        call("administracion/usuarios/$id", HttpMethod.Delete)
    }

    // --- SPRINT 2 ---
    suspend fun cocina(): List<PedidoDto> = call("cocina/pedidos").body()
    suspend fun marcarPlatoListo(idDetalle: Long) {
        call("pedidos/detalle/$idDetalle", HttpMethod.Patch)
    }
    suspend fun marcarPedidoListoCocina(idPedido: Long): PedidoDto =
        call("pedidos/$idPedido/listo-cocina", HttpMethod.Patch).body()
    suspend fun resumenPago(idPedido: Long): ResumenPagoDto =
        call("pedidos/$idPedido/resumen-pago").body()
    suspend fun cambiarDisponibilidad(idProducto: Long, disponible: Boolean) {
        call("menu/disponibilidad", HttpMethod.Patch, DisponibilidadProductoRequest(idProducto, disponible))
    }

    // Caja (Sprint 2 & 3)
    suspend fun aperturaCaja(montoInicial: Double): TurnoCajaResponse =
        call("caja/apertura", HttpMethod.Post, AperturaCajaRequest(montoInicial)).body()

    suspend fun turnoAbierto(): TurnoCajaResponse? {
        return try { call("caja/turno-abierto").body<TurnoCajaResponse>() }
        catch (e: FalloApi) { if (e.codigo == 404) null else throw e }
    }

    suspend fun cobrarEfectivo(b: CobroEfectivoRequest): RespuestaPagoDto =
        call("caja/cobrar", HttpMethod.Post, b).body()

    suspend fun cobrarDigital(b: CobroDigitalRequest): RespuestaPagoDto =
        call("caja/cobrar-digital", HttpMethod.Post, b).body()

    suspend fun cobrarMixto(b: CobroMixtoRequest): RespuestaPagoDto =
        call("caja/cobrar-mixto", HttpMethod.Post, b).body()

    suspend fun cierreCaja(b: CierreCajaRequest): CierreCajaResponse =
        call("caja/cierre", HttpMethod.Post, b).body()

    suspend fun cerrarTurnoPorId(idTurno: Long, b: CierreCajaRequest): CierreCajaResponse =
        call("caja/turnos/$idTurno/cierre", HttpMethod.Post, b).body()

    suspend fun resumenTurnoActual(): ResumenTurnoCajaDto? {
        return try { call("caja/turnos/resumen-actual").body<ResumenTurnoCajaDto>() }
        catch (e: FalloApi) { if (e.codigo == 404) null else throw e }
    }

    suspend fun turnosCaja(): List<ResumenTurnoCajaDto> =
        call("caja/turnos").body()

    suspend fun simularTarjeta(b: SolicitudSimularTarjeta): RespuestaSimuladorTarjeta =
        call("caja/simulador-tarjeta", HttpMethod.Post, b).body()

    suspend fun emitirComprobanteSunat(b: SolicitudEmitirComprobante): RespuestaComprobanteSunat =
        call("comprobantes/emitir", HttpMethod.Post, b).body()

    /** Reenvía el XML ya preparado conservando el mismo comprobante y correlativo. */
    suspend fun reintentarComprobante(idComprobante: Long): RespuestaComprobanteSunat =
        call("comprobantes/$idComprobante/reenviar", HttpMethod.Post).body()

    // --- SPRINT 3 ---
    suspend fun buscarCliente(tipo: String, numero: String): ClienteDto? {
        return try { call("clientes/$tipo/$numero").body<ClienteDto>() }
        catch (e: FalloApi) { if (e.codigo == 404) null else throw e }
    }

    suspend fun guardarCliente(b: ClienteDto) {
        call("clientes", HttpMethod.Put, b)
    }

    suspend fun ticketWhatsApp(b: TicketWhatsAppRequest): RespuestaTicketWhatsAppDto =
        call("tickets/whatsapp", HttpMethod.Post, b).body()

    suspend fun descargarPdfComprobante(idComprobante: Long): ByteArray =
        call("comprobantes/$idComprobante/pdf", accept = ContentType.Application.Pdf).readBytes()

    suspend fun aplicarDescuento(idPedido: Long, b: DescuentoPedidoRequest) {
        call("pedidos/$idPedido/descuento", HttpMethod.Patch, b)
    }

    suspend fun anularPedido(idPedido: Long, b: AnularPedidoRequest) {
        call("pedidos/$idPedido/anular", HttpMethod.Post, b)
    }
    suspend fun eliminarPedido(idPedido: Long) {
        call("pedidos/$idPedido", HttpMethod.Delete)
    }

    // Inventario
    suspend fun insumos(): List<InsumoDto> = call("inventario/insumos").body()
    suspend fun crearInsumo(b: CrearInsumoRequest) { call("inventario/insumos", HttpMethod.Post, b) }
    suspend fun alertasStock(): List<InsumoDto> = call("inventario/alertas").body()
    suspend fun guardarReceta(idProducto: Long, ingredientes: List<IngredienteRecetaDto>) {
        call("inventario/recetas/$idProducto", HttpMethod.Put, ingredientes)
    }
    suspend fun registrarCompra(b: CompraRequest) { call("inventario/compras", HttpMethod.Post, b) }
    suspend fun registrarMerma(b: MermaRequest) { call("inventario/mermas", HttpMethod.Post, b) }

    // Reportes & Auditoría
    suspend fun reporteVentasPorHora(): List<VentaPorHoraDto> = call("reportes/ventas-por-hora").body()
    suspend fun reportePlatosPopulares(): List<PlatoPopularDto> = call("reportes/platos-populares").body()
    suspend fun auditoriaPedidos(): List<AuditoriaPedidoDto> = call("auditoria/pedidos").body()

    // Administración Mesas (solo ADMINISTRADOR)
    suspend fun mesasAdmin(): List<Mesa> = call("mesas/administracion?incluirInactivas=true").body()
    suspend fun crearMesa(b: SolicitudMesaAdmin): Mesa = call("mesas/administracion", HttpMethod.Post, b).body()
    suspend fun actualizarMesa(idMesa: Long, b: SolicitudMesaAdmin): Mesa = call("mesas/administracion/$idMesa", HttpMethod.Put, b).body()
    suspend fun desactivarMesa(idMesa: Long) { call("mesas/administracion/$idMesa", HttpMethod.Delete) }
    suspend fun restaurarMesa(idMesa: Long): Mesa = call("mesas/administracion/$idMesa/restaurar", HttpMethod.Patch).body()
    suspend fun marcarMesaFueraServicio(idMesa: Long): Mesa = call("mesas/administracion/$idMesa/fuera-servicio", HttpMethod.Patch).body()
    suspend fun habilitarMesa(idMesa: Long): Mesa = call("mesas/administracion/$idMesa/habilitar", HttpMethod.Patch).body()

    // Administración Menú / Productos (solo ADMINISTRADOR)
    suspend fun productosAdmin(): List<ProductoAdminDto> = call("menu/administracion/productos?incluirInactivos=true").body()
    suspend fun categoriasAdmin(): List<CategoriaAdminDto> = call("menu/administracion/categorias?incluirInactivas=false").body()
    suspend fun estacionesAdmin(): List<EstacionCocinaDto> = call("menu/administracion/estaciones").body()
    suspend fun crearProductoAdmin(b: SolicitudProductoAdmin): ProductoAdminDto = call("menu/administracion/productos", HttpMethod.Post, b).body()
    suspend fun actualizarProductoAdmin(idProducto: Long, b: SolicitudProductoAdmin): ProductoAdminDto = call("menu/administracion/productos/$idProducto", HttpMethod.Put, b).body()
    suspend fun desactivarProductoAdmin(idProducto: Long) { call("menu/administracion/productos/$idProducto", HttpMethod.Delete) }
    suspend fun restaurarProductoAdmin(idProducto: Long): ProductoAdminDto = call("menu/administracion/productos/$idProducto/restaurar", HttpMethod.Patch).body()

    fun websocketUrl(): String =
        store.servidor.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://").trimEnd('/') + "/ws/cocina"

    fun token() = session.token.orEmpty()
}
