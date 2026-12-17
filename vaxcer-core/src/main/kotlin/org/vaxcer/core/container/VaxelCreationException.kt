package org.vaxcer.core.container

/** Indicates that Vaxel registration or creation failed during startup. */
public open class VaxelCreationException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

public class NoSuchVaxelException(message: String) : VaxelCreationException(message)

public class NoUniqueVaxelException(message: String) : VaxelCreationException(message)

public class CircularDependencyException(message: String) : VaxelCreationException(message)
