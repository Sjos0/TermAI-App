package com.example.data

import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Buffer circular em memória para diagnóstico rápido no aparelho.
 * Registra apenas etapas, códigos HTTP, latências e mensagens seguras (nunca tokens ou códigos de pareamento).
 */
object AppDiagnostics {
    private const val MAX_ENTRIES = 100
    private val entries = ArrayDeque<String>(MAX_ENTRIES)
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun log(event: String) {
        val ts = timeFormat.format(Date())
        if (entries.size >= MAX_ENTRIES) {
            entries.removeFirst()
        }
        entries.addLast("$ts | $event")
    }

    @Synchronized
    fun format(): String =
        if (entries.isEmpty()) "Nenhum registro ainda. Tente conectar para gerar eventos."
        else entries.joinToString("\n")

    @Synchronized
    fun clear() {
        entries.clear()
    }
}
