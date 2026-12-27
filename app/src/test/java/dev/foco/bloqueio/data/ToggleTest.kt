package dev.foco.bloqueio.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToggleTest {
    @Test fun `cada opção liga e desliga só a si mesma`() {
        val base = AppConfig()
        Toggle.entries.forEach { t ->
            assertTrue("$t começa ligada", t.isOn(base))
            val off = t.set(base, false)
            assertFalse("$t desligou", t.isOn(off))
            Toggle.entries.filter { it != t }.forEach { other -> assertTrue("$other não mudou", other.isOn(off)) }
            assertTrue("$t religou", t.isOn(t.set(off, true)))
        }
    }

    @Test fun `horário de religar sobrevive ao salvar e ler`() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val c = AppConfig(reenableAt = mapOf(Toggle.SOCIAL_QUOTA to 123L), notGames = listOf("level.tool"))
        val back = json.decodeFromString(AppConfig.serializer(), json.encodeToString(AppConfig.serializer(), c))
        assertEquals(c.reenableAt, back.reenableAt)
        assertEquals(c.notGames, back.notGames)
    }

    @Test fun `config antiga sem os campos novos ainda carrega`() {
        val json = Json { ignoreUnknownKeys = true }
        val old = json.decodeFromString(AppConfig.serializer(), """{"rules":[],"vpn":{"retryMinutes":5,"probeOnlyScreenOff":true}}""")
        assertTrue(old.reenableAt.isEmpty())
        assertTrue(old.vpn.enabled)
        assertEquals("", old.vpn.serverIp)
    }
}
