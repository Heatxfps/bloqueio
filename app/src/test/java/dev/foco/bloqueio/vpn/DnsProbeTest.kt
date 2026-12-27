package dev.foco.bloqueio.vpn

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsProbeTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test fun `monta a pergunta no formato do DNS`() {
        assertArrayEquals(
            bytes(0xAB, 0xCD, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 1, 'a'.code, 2, 'b'.code, 'r'.code, 0, 0, 1, 0, 1),
            DnsProbe.query(0xABCD, "a.br"),
        )
    }

    @Test fun `só aceita resposta válida, sem erro e com registro`() {
        fun reply(id: Int = 0xABCD, flags: Int = 0x8180, answers: Int = 1) =
            bytes(id shr 8, id, flags shr 8, flags, 0, 1, 0, answers, 0, 0, 0, 0)
        fun ok(b: ByteArray) = DnsProbe.isAnswer(b, b.size, 0xABCD)
        assertTrue(ok(reply()))
        assertFalse("outra pergunta", ok(reply(id = 1)))
        assertFalse("é pergunta, não resposta", ok(reply(flags = 0x0100)))
        assertFalse("SERVFAIL", ok(reply(flags = 0x8182)))
        assertFalse("sem registro", ok(reply(answers = 0)))
        assertFalse("cortada", ok(bytes(0xAB, 0xCD)))
    }
}
