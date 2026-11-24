// Autor: Randy Huaman
package pe.edu.upeu.nullpointerpos

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import pe.edu.upeu.nullpointerpos.data.local.LocalStore
import pe.edu.upeu.nullpointerpos.data.mapper.*
import pe.edu.upeu.nullpointerpos.data.remote.*
import pe.edu.upeu.nullpointerpos.data.remote.dto.*
import pe.edu.upeu.nullpointerpos.domain.model.*
import pe.edu.upeu.nullpointerpos.domain.repository.FalloApi
import pe.edu.upeu.nullpointerpos.platform.Preferencias
import kotlin.test.*

class ContratoApiTest {
    private val prefs = object : Preferencias {
        val data = mutableMapOf<String,String>()
        override fun leer(clave: String) = data[clave]
        override fun guardar(clave: String, valor: String) { data[clave] = valor }
    }
    @Test fun importesExactos() {
        assertEquals(1990L, centimos("19.90"))
        assertEquals(1L, centimos("0.01"))
        assertEquals(100L, centimos("1"))
        assertFailsWith<IllegalArgumentException> { centimos("1.999") }
    }

    @Test fun offlineExpiraSesionYConservaMetadatosDeCola() {
        val store = LocalStore(prefs).apply { servidor = "http://localhost:8080" }
        val sesion = Sesion("jwt-offline", Usuario(7L, "MOZ001", "Mozo", "MOZO"))
        store.guardarUltimaSesion(sesion, store.huellaOffline("MOZ001", "1234"))

        assertTrue(store.sesionOfflineVigente("MOZ001", "1234"))
        prefs.data["sesion_guardada:http://localhost:8080"] = "0"
        assertFalse(store.sesionOfflineVigente("MOZ001", "1234"))

        store.guardarColaSync(
            "MOZ001",
            listOf(AccionPendienteSync("local-1", TipoAccionSync.ENVIAR_PEDIDO_MOZO, "idem-1", "Pedido offline"))
        )
        assertTrue(store.colaSync("MOZ001").single().creadaEnEpochMs > 0L)
    }
    @Test fun loginUsaContratoReal() = runTest {
        val engine = MockEngine { request ->
            assertEquals("/api/v1/autenticacion/iniciar-sesion", request.url.encodedPath)
            assertEquals(HttpMethod.Post, request.method)
            assertNull(request.headers[HttpHeaders.Authorization])
            respond("""{"token":"jwt","tipoToken":"Bearer","expiraEnSegundos":3600,"usuario":{"idUsuario":2,"codigoTrabajador":"MOZ001","nombreCompleto":"Mozo","rol":"MOZO"}}""", headers = headersOf(HttpHeaders.ContentType,"application/json"))
        }
        val client = HttpClient(engine) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys=true }) } }
        val store = LocalStore(prefs).apply { servidor="http://localhost:8080" }
        try {
            val response = PosApi(client,store,SessionContext()).login("MOZ001","1234")
            assertEquals("MOZ001",response.usuario.codigoTrabajador)
            assertEquals("jwt",response.token)
        } finally { client.close() }
    }
    @Test fun envioDesenvuelvePedidoYConservaImportes() = runTest {
        val engine = MockEngine { request ->
            assertEquals("/api/v1/pedidos/9/enviar-cocina",request.url.encodedPath)
            assertEquals(HttpMethod.Post,request.method)
            assertEquals("Bearer jwt",request.headers[HttpHeaders.Authorization])
            respond("""{"mensaje":"Pedido enviado a cocina correctamente.","pedido":{"idPedido":9,"codigoPedido":"NP-ABC","idMesa":1,"codigoMesa":"M01","codigoMozo":"MOZ001","estado":"ENVIADO_COCINA","importeTotal":39.80,"fechaEnvio":"2026-11-05T12:00:00Z","detalles":[{"idProducto":1,"nombreProducto":"Pollo","cantidad":2,"precioUnitario":19.90,"observaciones":"Sin crema"}]}}""", headers=headersOf(HttpHeaders.ContentType,"application/json"))
        }
        val client=HttpClient(engine){install(ContentNegotiation){json(Json{ignoreUnknownKeys=true})}}
        val store=LocalStore(prefs).apply{servidor="http://localhost:8080"}
        val session=SessionContext().apply{token="jwt"}
        try {
            val pedido=PosApi(client,store,session).enviar(9).pedido.dominio()
            assertEquals(3980L,pedido.importeCentimos)
            assertEquals("Sin crema",pedido.lineas.single().observaciones)
        } finally { client.close() }
    }
    @Test fun contratosSunatTarjetaYAuditoriaAlineadosConBackend() = runTest {
        val jsonParser = Json { ignoreUnknownKeys = true }
        val compJson = """{"idComprobante":1,"idPedido":9,"idPago":4,"tipoComprobante":"BOLETA","serie":"B001","correlativo":1,"numeroCompleto":"B001-00000001","fechaEmision":"2026-11-25T07:50:00Z","denominacionReceptor":"CLIENTE DE PRUEBA","totalGravado":55.08,"totalIgv":9.92,"totalImporte":65.00,"hashCpe":"abcd1234efgh","estadoSunat":"ACEPTADO","descripcionCdr":"Aceptado SUNAT","cadenaQr":"20609123456|03|B001|00000001|9.92|65.00|2026-11-25|1|12345678|abcd|"}"""
        val comp = jsonParser.decodeFromString<RespuestaComprobanteSunat>(compJson)
        assertEquals("B001-00000001", comp.numeroFinal)
        assertEquals("abcd1234efgh", comp.hashFinal)
        assertEquals("CLIENTE DE PRUEBA", comp.receptorFinal)

        val tarjetaJson = """{"aprobado":true,"marca":"VISA","codigoAutorizacion":"AUTH-1122","numeroOperacion":"VOUCH-9988","ultimosCuatroDigitos":"0366","titular":"RANDY HUAMAN","mensaje":"Aprobado"}"""
        val tarjeta = jsonParser.decodeFromString<RespuestaSimuladorTarjeta>(tarjetaJson)
        assertTrue(tarjeta.aprobadaFinal)
        assertEquals("VISA", tarjeta.marcaFinal)
        assertEquals("VOUCH-9988", tarjeta.numeroOperacionFinal)
        assertEquals("0366", tarjeta.ultimos4Final)

        val audJson = """{"id_registro_auditoria":5,"id_usuario_actor":1,"accion":"MESA_BLOQUEADA","nombre_entidad":"MESA","id_entidad":"M01","motivo":null,"fecha_creacion":"2026-11-25T07:50:00Z"}"""
        val aud = jsonParser.decodeFromString<AuditoriaPedidoDto>(audJson).dominio()
        assertEquals("MESA", aud.nombreEntidad)
        assertEquals("", aud.motivo)
        assertEquals("1", aud.usuario)
    }
    @Test fun localStoreRespetaLocalhostYIpPersonalizada() {
        val store = LocalStore(prefs)
        store.servidor = "http://localhost:8080"
        assertEquals("http://localhost:8080", store.servidor)
        store.servidor = "http://10.0.2.2:8080"
        assertEquals("http://10.0.2.2:8080", store.servidor)
        store.servidor = "http://10.40.50.120:8080"
        assertEquals("http://10.40.50.120:8080", store.servidor)
    }

    @Test fun whatsappPdfYDescargaComprobanteConMockEngine() = runTest {
        val jsonParser = Json { ignoreUnknownKeys = true }
        val errorDto = jsonParser.decodeFromString<RespuestaTicketWhatsAppDto>(
            """{"idTicket":15,"estado":"ERROR_ENVIO","mensaje":"Número inválido","detalle":"Green-API 400"}"""
        )
        assertEquals(15L, errorDto.idTicket)
        assertEquals("ERROR_ENVIO", errorDto.estado)
        assertEquals("Green-API 400", errorDto.detalle)

        val pdfEsperado = "%PDF-1.4\n1 0 obj\n%%EOF".encodeToByteArray()
        val engine = MockEngine { request ->
            assertEquals("Bearer jwt", request.headers[HttpHeaders.Authorization])
            when (request.url.encodedPath) {
                "/api/v1/tickets/whatsapp" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    respond(
                        """{"idTicket":21,"estado":"ENVIADO","archivoPdf":"B001-00000001.pdf","mensaje":"PDF enviado correctamente por WhatsApp","detalle":"idMessage=BAE5A","contenido":"Ticket 80mm"}""",
                        headers = headersOf(HttpHeaders.ContentType, "application/json")
                    )
                }
                "/api/v1/comprobantes/1/pdf" -> {
                    assertEquals(HttpMethod.Get, request.method)
                    val acceptHeader = request.headers.getAll(HttpHeaders.Accept).orEmpty().joinToString(",")
                    assertTrue(
                        acceptHeader.contains("application/pdf", ignoreCase = true),
                        "Se esperaba Accept con application/pdf, pero se recibió: $acceptHeader"
                    )
                    respond(
                        content = pdfEsperado,
                        headers = headersOf(HttpHeaders.ContentType, "application/pdf")
                    )
                }
                else -> error("Ruta inesperada: ${request.url.encodedPath}")
            }
        }
        val client = HttpClient(engine) { install(ContentNegotiation) { json(jsonParser) } }
        val store = LocalStore(prefs).apply { servidor = "http://localhost:8080" }
        val session = SessionContext().apply { token = "jwt" }
        try {
            val api = PosApi(client, store, session)
            val resp = api.ticketWhatsApp(TicketWhatsAppRequest(idPedido = 9L, telefono = "51999888777"))
            assertEquals(21L, resp.idTicket)
            assertEquals("ENVIADO", resp.estado)
            assertEquals("B001-00000001.pdf", resp.archivoPdf)

            val pdfBytes = api.descargarPdfComprobante(1L)
            assertTrue(pdfBytes.contentEquals(pdfEsperado))
        } finally {
            client.close()
        }
    }

    @Test fun consultaClienteApisperuMapeaEstadoCondicionYOrigen() = runTest {
        val jsonParser = Json { ignoreUnknownKeys = true }
        val engine = MockEngine { request ->
            assertEquals("/api/v1/clientes/RUC/20131312955", request.url.encodedPath)
            assertEquals("Bearer jwt", request.headers[HttpHeaders.Authorization])
            respond(
                """{"tipoDocumento":"RUC","numeroDocumento":"20131312955","nombreCompleto":"SUNAT DEMO S.A.C.","razonSocial":"SUNAT DEMO S.A.C.","direccion":"AV. GARCILASO 1472","estadoSunat":"ACTIVO","condicionSunat":"HABIDO","origenDatos":"APISPERU","mensaje":"Datos verificados automáticamente vía APISPERU."}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = HttpClient(engine) { install(ContentNegotiation) { json(jsonParser) } }
        val store = LocalStore(prefs).apply { servidor = "http://localhost:8080" }
        val session = SessionContext().apply { token = "jwt" }
        try {
            val api = PosApi(client, store, session)
            val repo = pe.edu.upeu.nullpointerpos.data.repository.PosRepositoryRest(api, CocinaSocket(api))
            val cli = repo.buscarCliente("ruc", "20131312955")
            assertNotNull(cli)
            assertEquals("SUNAT DEMO S.A.C.", cli.razonSocial)
            assertEquals("AV. GARCILASO 1472", cli.direccion)
            assertEquals("ACTIVO", cli.estadoSunat)
            assertEquals("HABIDO", cli.condicion)
            assertEquals("APISPERU", cli.origenDatos)
        } finally {
            client.close()
        }
    }

    @Test fun cacheYColaOfflinePersistenYSincronizanConBackend() = runTest {
        val store = LocalStore(prefs).apply { servidor = "http://localhost:8080" }
        val sesion = pe.edu.upeu.nullpointerpos.domain.model.Sesion(
            token = "jwt-offline",
            usuario = pe.edu.upeu.nullpointerpos.domain.model.Usuario(2L, "MOZ001", "Mozo Demo", "MOZO")
        )
        store.guardarUltimaSesion(sesion, store.huellaOffline("MOZ001", "1234"))
        assertTrue(store.verificarPinOffline("moz001", "1234"))
        assertFalse(store.verificarPinOffline("MOZ001", "0000"))

        val accion = pe.edu.upeu.nullpointerpos.domain.model.AccionPendienteSync(
            idLocal = "sync-1",
            tipo = pe.edu.upeu.nullpointerpos.domain.model.TipoAccionSync.ENVIAR_PEDIDO_MOZO,
            llaveIdempotencia = "PED-1-100",
            descripcion = "Pedido M01",
            idMesa = 1L,
            codigoMesa = "M01",
            lineas = listOf(pe.edu.upeu.nullpointerpos.domain.model.Linea(10L, "1/4 Pollo", 2200L, 2))
        )
        store.guardarColaSync("MOZ001", listOf(accion))
        assertEquals("PED-1-100", store.colaSync("MOZ001").single().llaveIdempotencia)

        val jsonParser = Json { ignoreUnknownKeys = true }
        val engine = MockEngine { request ->
            assertEquals("Bearer jwt", request.headers[HttpHeaders.Authorization])
            when (request.url.encodedPath) {
                "/api/v1/pedidos/sincronizar" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    respond(
                        """{"idPedido":55,"codigoPedido":"NP-055","idMesa":1,"codigoMesa":"M01","codigoMozo":"MOZ001","estado":"ENVIADO_COCINA","importeTotal":44.00,"detalles":[{"idDetallePedido":9,"idProducto":10,"nombreProducto":"1/4 Pollo","cantidad":2,"precioUnitario":22.00,"estado":"PENDIENTE"}]}""",
                        headers = headersOf(HttpHeaders.ContentType, "application/json")
                    )
                }
                "/api/v1/pedidos/55/listo-cocina" -> {
                    assertEquals(HttpMethod.Patch, request.method)
                    respond(
                        """{"idPedido":55,"codigoPedido":"NP-055","idMesa":1,"codigoMesa":"M01","codigoMozo":"MOZ001","estado":"LISTO","importeTotal":44.00,"detalles":[{"idDetallePedido":9,"idProducto":10,"nombreProducto":"1/4 Pollo","cantidad":2,"precioUnitario":22.00,"estado":"LISTO"}]}""",
                        headers = headersOf(HttpHeaders.ContentType, "application/json")
                    )
                }
                else -> error("Ruta inesperada: ${request.url.encodedPath}")
            }
        }
        val client = HttpClient(engine) { install(ContentNegotiation) { json(jsonParser) } }
        val session = SessionContext().apply { token = "jwt" }
        try {
            val api = PosApi(client, store, session)
            val repo = pe.edu.upeu.nullpointerpos.data.repository.PosRepositoryRest(api, CocinaSocket(api))
            val sync = repo.sincronizarPedidoOffline(1L, "Sin ají", accion.lineas, "PED-1-100", true, "2026-11-25T15:50:00-05:00")
            assertEquals("ENVIADO_COCINA", sync.estado)
            assertEquals(55L, sync.idPedido)

            val listo = repo.marcarPedidoListoCocina(55L)
            assertEquals("LISTO", listo.estado)
        } finally {
            client.close()
        }
    }
}
