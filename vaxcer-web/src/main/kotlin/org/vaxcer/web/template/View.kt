package org.vaxcer.web.template

/**
 * A template name and the values that the template reads. A handler that returns it responds with the rendered page as `text/html`.
 * Wrap it in a `ResponseEntity` to set the status or headers. Rendering requires a [TemplateEngine] Vaxel.
 */
public class View(public val template: String, public val model: Map<String, Any?> = emptyMap()) {
    public constructor(template: String, vararg model: Pair<String, Any?>) : this(template, model.toMap())
}

/** Connects a template library to [View]. The application chooses the library and registers one implementation as a Vaxel. */
public fun interface TemplateEngine {
    /**
     * Returns the rendered text. Runs on the blocking worker pool, so it can read template files.
     * The engine is responsible for escaping model values.
     */
    public fun render(template: String, model: Map<String, Any?>): String
}
