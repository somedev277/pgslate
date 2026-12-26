package com.pgslate.android.util

import com.pgslate.android.db.SchemaFk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SqlAssistTest {
    private val schema = SqlAssist.Schema(
        mapOf(
            "clientes" to listOf("id", "nombre", "ciudad", "email"),
            "pedidos" to listOf("id", "cliente_id", "fecha", "estado", "total"),
            "productos" to listOf("id", "nombre", "precio"),
        ),
        listOf(SchemaFk("pedidos", "cliente_id", "clientes", "id")),
    )

    private fun labels(text: String, cursor: Int = text.length, values: List<String>? = null) =
        SqlAssist.suggest(text, cursor, schema, values).items.map { it.label }

    private fun pick(text: String, label: String, values: List<String>? = null): String {
        val r = SqlAssist.suggest(text, text.length, schema, values)
        val item = r.items.first { it.label == label }
        val (t, c) = SqlAssist.apply(text, text.length, item, r)
        return t.substring(0, c) + "|" + t.substring(c)
    }

    @Test fun tablesAfterFrom() {
        assertEquals(listOf("clientes", "pedidos", "productos"), labels("SELECT * FROM "))
        assertEquals("pedidos", labels("SELECT * FROM pedi").first())
        assertEquals("pedidos", labels("select * from pdeidos").first()) // con error de dedo
    }

    @Test fun pickingTableAddsSemicolon() {
        assertEquals("SELECT * FROM clientes|;", pick("SELECT * FROM cli", "clientes"))
    }

    @Test fun afterTableComesWhere() {
        val l = labels("SELECT * FROM clientes")
        assertEquals("WHERE", l.first())
        assertEquals("SELECT * FROM clientes WHERE|;", pick("SELECT * FROM clientes", "WHERE"))
    }

    @Test fun columnsOfTheQueryTable() {
        val l = labels("SELECT * FROM clientes WHERE ")
        assertTrue(l.containsAll(listOf("nombre", "ciudad")))
        assertTrue("fecha" !in l)
        assertEquals("nombre", labels("SELECT * FROM clientes WHERE nom").first())
    }

    @Test fun columnsInSelectBeforeFromIsTyped() {
        val l = labels("SELECT  FROM pedidos", cursor = 7)
        assertTrue("estado" in l)
    }

    @Test fun operatorsThenValues() {
        assertTrue("=" in labels("SELECT * FROM clientes WHERE ciudad "))
        val r = SqlAssist.suggest("SELECT * FROM clientes WHERE ciudad = ", 38, schema, null)
        assertEquals("clientes", r.valueTarget?.table)
        assertEquals("ciudad", r.valueTarget?.column)
        assertEquals("SELECT * FROM clientes WHERE ciudad = 'León'|;", pick("SELECT * FROM clientes WHERE ciudad = ", "León", listOf("Puebla", "León")))
        assertEquals("SELECT * FROM clientes WHERE ciudad = 'León'|;", pick("SELECT * FROM clientes WHERE ciudad = 'le", "León", listOf("Puebla", "León")))
        assertEquals("SELECT * FROM clientes WHERE ciudad LIKE '%León%'|;", pick("SELECT * FROM clientes WHERE ciudad LIKE ", "León", listOf("León")))
        assertEquals("SELECT * FROM pedidos WHERE total > 5|;", pick("SELECT * FROM pedidos WHERE total > ", "5", listOf("5", "10")))
    }

    @Test fun afterValueAndOr() {
        assertEquals("AND", labels("SELECT * FROM clientes WHERE ciudad = 'León' ").first())
        assertTrue("nombre" in labels("SELECT * FROM clientes WHERE ciudad = 'León' AND "))
    }

    @Test fun aliasesAndJoin() {
        assertEquals(listOf("p.*", "p.id", "p.cliente_id", "p.fecha", "p.estado", "p.total"), labels("SELECT p. FROM pedidos p", cursor = 9))
        val j = labels("SELECT * FROM pedidos p JOIN clientes c ")
        assertEquals("ON c.id = p.cliente_id", j.first())
        assertTrue("c.nombre" in labels("SELECT * FROM pedidos p JOIN clientes c ON c.id = p.cliente_id WHERE "))
    }

    @Test fun existingSemicolonIsKept() {
        assertEquals("SELECT * FROM clientes|;", pick("SELECT * FROM cli;".dropLast(1), "clientes"))
        val t = "SELECT * FROM cli;"
        val r = SqlAssist.suggest(t, 17, schema, null)
        val (out, c) = SqlAssist.apply(t, 17, r.items.first { it.label == "clientes" }, r)
        assertEquals("SELECT * FROM clientes|;", out.substring(0, c) + "|" + out.substring(c))
    }

    @Test fun secondStatement() {
        assertEquals(listOf("clientes", "pedidos", "productos"), labels("SELECT 1;\nSELECT * FROM "))
        assertEquals("SELECT * FROM", labels("SELECT 1;\n").first())
    }

    @Test fun insertAndUpdate() {
        assertEquals("(nombre, precio) VALUES (…)", labels("INSERT INTO productos ").first())
        assertEquals("SET", labels("UPDATE productos ").first())
        assertTrue("precio" in labels("UPDATE productos SET "))
    }

    @Test fun orderBy() {
        assertTrue("fecha" in labels("SELECT * FROM pedidos ORDER BY "))
        assertEquals("DESC", labels("SELECT * FROM pedidos ORDER BY fecha ").first())
    }

    @Test fun commentNoSuggestions() {
        assertTrue(labels("-- SELECT * FROM ").isEmpty())
    }
}
