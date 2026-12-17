package org.vaxcer.core.container

import io.github.classgraph.ClassGraph
import org.vaxcer.core.Component
import kotlin.reflect.KClass

/** Finds concrete classes annotated with `@Component` or one of its meta-annotated stereotypes. */
internal object ComponentScanner {
    fun scan(vararg packages: String): List<KClass<*>> =
        scan(packages) { result, loader ->
            result.getClassesWithAnnotation(Component::class.java)
                .filter { !it.isInterfaceOrAnnotation && !it.isAbstract }
                .map { Class.forName(it.name, false, loader) }
                // The container cannot instantiate anonymous, local, or non-static inner classes.
                .filter { !it.isAnonymousClass && !it.isLocalClass && (it.enclosingClass == null || java.lang.reflect.Modifier.isStatic(it.modifiers)) }
                .map { it.kotlin }
        }

    fun interfacesAnnotatedWith(annotation: KClass<out Annotation>, packages: Array<out String>): List<KClass<*>> =
        scan(packages) { result, loader ->
            result.getClassesWithAnnotation(annotation.java)
                .filter { it.isInterface && !it.isAnnotation }
                .map { Class.forName(it.name, false, loader).kotlin }
        }

    private fun scan(
        packages: Array<out String>,
        select: (io.github.classgraph.ScanResult, ClassLoader) -> List<KClass<*>>,
    ): List<KClass<*>> {
        require(packages.isNotEmpty()) { "Specify at least one package to scan" }
        val loader = Thread.currentThread().contextClassLoader ?: ComponentScanner::class.java.classLoader
        ClassGraph()
            .enableClasspath()
            .enableNonSystemModules()
            .enableClassInfo()
            .enableAnnotationInfo()
            .acceptPackages(*packages)
            .scan()
            .use { result -> return select(result, loader).sortedBy { it.java.name } }
    }
}
