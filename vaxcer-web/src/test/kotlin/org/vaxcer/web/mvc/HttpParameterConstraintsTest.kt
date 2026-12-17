package org.vaxcer.web.mvc

import jakarta.validation.constraints.Size
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HttpParameterConstraintsTest {
    private interface Batch<T> {
        fun save(@Size(min = 2) names: Array<T>)
        fun saveGroups(@Size(min = 2) groups: Array<Array<T>>)
    }

    private class IntegerBatch : Batch<Int> {
        override fun save(names: Array<Int>) {}
        override fun saveGroups(groups: Array<Array<Int>>) {}
        fun save(names: IntArray) {}
        fun save(names: Array<String>) {}
    }

    @Test
    fun `when a handler specializes generic array parameters then it inherits constraints across array dimensions`() {
        val type = IntegerBatch::class
        for ((name, array) in listOf("save" to Array<Int>::class.java, "saveGroups" to Array<Array<Int>>::class.java)) {
            val method = type.java.getDeclaredMethod(name, array)
            val binding = firstConstrainedBinding(httpParameterDeclarations(type, method), listOf("body"))
            assertEquals(Batch::class.java, binding?.method?.declaringClass)
            assertEquals(name, binding?.method?.name)
        }
    }

    @Test
    fun `when an array overload has another element type then it does not inherit the constraint`() {
        val type = IntegerBatch::class
        for (array in listOf(IntArray::class.java, Array<String>::class.java)) {
            val method = type.java.getDeclaredMethod("save", array)
            assertNull(firstConstrainedBinding(httpParameterDeclarations(type, method), listOf("body")))
        }
    }
}
