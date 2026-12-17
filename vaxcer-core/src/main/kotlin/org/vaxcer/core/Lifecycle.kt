package org.vaxcer.core

/** Marks a parameterless method to call immediately after dependency injection. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
public annotation class PostConstruct

/**
 * Marks a parameterless method to call at shutdown. The container closes Vaxels in reverse creation order.
 * The container also calls `close()` on [AutoCloseable] Vaxels.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
public annotation class PreDestroy
