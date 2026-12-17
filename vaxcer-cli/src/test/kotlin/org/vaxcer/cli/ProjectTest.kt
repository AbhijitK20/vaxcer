package org.vaxcer.cli

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProjectTest {
    @Test
    fun `invalid path components and reserved package names fail validation`() {
        for (name in listOf("..", "../demo", "a/b", "C:\\demo", "nul", "CON", "two words")) {
            assertFailsWith<IllegalArgumentException> { Project.parse(listOf(name)) }
        }
        for (pkg in listOf("my..service", "co.class", "a.b/c", "com.42", "com.aux", "kotlin.app", "java.example")) {
            assertFailsWith<IllegalArgumentException> { Project.parse(listOf("demo", "--package", pkg)) }
        }
    }

    @Test
    fun `incomplete and unknown options are rejected before rendering`() {
        for (options in listOf("--features", "--features redis,", "--features kafka", "--package a --package b", "--other x")) {
            assertFailsWith<IllegalArgumentException> { Project.parse(listOf("demo") + options.split(' ')) }
        }
    }

    @Test
    fun `the default project contains only the base dependency`() {
        val files = Project.parse(listOf("demo")).files()
        assertEquals("""rootProject.name = "demo"""", files.getValue("settings.gradle.kts"))
        val script = files.getValue("build.gradle.kts")
        assertTrue("com.example.AppKt" in script)
        assertTrue("org.vaxcer:vaxcer:" in script)
        assertFalse("org.vaxcer:vaxcer-" in script)
        assertFalse("com.google.devtools.ksp" in script)
    }

    @Test
    fun `the selected package and features determine sources dependencies and configuration`() {
        val files = Project.parse(listOf(
            "orders-api", "--features", "postgres,ksp,postgres,openapi", "--package", "com.example.orders",
        )).files()
        val script = files.getValue("build.gradle.kts")
        assertTrue("com.example.orders.AppKt" in script)
        val source = "src/main/kotlin/com/example/orders"
        val targets141 = "org.vaxcer:vaxcer:1.4.1" in script
        val vaxcerPackage = if (targets141) "io.vaxcer" else "org.vaxcer"
        assertTrue("import $vaxcerPackage.runVaxcer" in files.getValue("$source/App.kt"))
        assertTrue("import $vaxcerPackage.web.annotation.Controller" in files.getValue("$source/HelloController.kt"))
        assertTrue("com.google.devtools.ksp" in script)
        assertTrue("vaxcer-ksp:" in script)
        assertEquals(targets141, "vaxcer-openapi:" in script)
        assertTrue("org.postgresql:r2dbc-postgresql:" in script)
        assertEquals(1, script.lines().count { "vaxcer-data:" in it })
        assertFalse("redis" in script)
        val config = files.getValue("src/main/resources/application.toml")
        assertTrue("DB_PASSWORD" in config)
        assertTrue("[vaxcer.openapi]" in config)
        assertFalse("redis" in config)
    }
}
