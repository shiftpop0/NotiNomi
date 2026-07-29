package com.notinomi.audioroutetest

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.PrintWriter
import java.io.StringWriter
import java.time.LocalTime
import java.time.format.DateTimeFormatter

class TestLog {
    private val formatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
    private val _lines = MutableStateFlow<List<String>>(emptyList())

    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    @Synchronized
    fun add(tag: String, message: String) {
        val line = "${LocalTime.now().format(formatter)} [$tag] $message"
        _lines.value = (_lines.value + line).takeLast(MAX_LINES)
    }

    fun exception(tag: String, message: String, throwable: Throwable) {
        add(tag, "$message: ${throwable.javaClass.simpleName}: ${throwable.message.orEmpty()}")
        val writer = StringWriter()
        throwable.printStackTrace(PrintWriter(writer))
        writer.toString()
            .lineSequence()
            .drop(1)
            .take(MAX_STACK_LINES)
            .forEach { add(tag, it.trim()) }
    }

    @Synchronized
    fun clear() {
        _lines.value = emptyList()
    }

    fun text(): String = _lines.value.joinToString(separator = "\n")

    private companion object {
        const val MAX_LINES = 500
        const val MAX_STACK_LINES = 20
    }
}

