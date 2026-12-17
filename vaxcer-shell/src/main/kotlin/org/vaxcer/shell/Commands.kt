package org.vaxcer.shell

import org.vaxcer.core.Component

/** Groups shell commands in a container-managed Vaxel. */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@Component
public annotation class ShellComponent(val name: String = "")

/** Registers a public function under a space-separated command path, such as "user list". */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
public annotation class Command(val name: String, val description: String = "")

/** A positional argument. The name is used in help and error messages. */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
public annotation class Argument(val name: String = "")

/** A named option, without the leading "--". Defaults to the Kotlin parameter name. */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
public annotation class Option(val name: String = "")
