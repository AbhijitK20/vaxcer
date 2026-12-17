package org.vaxcer.web.mvc

import org.vaxcer.web.http.RequestBodyStream
import org.vaxcer.web.validation.BodyValidator
import org.vaxcer.web.validation.FieldError
import org.vaxcer.web.validation.ValidationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.withIndex

/** Apply the same @Valid cascade to decoded bodies and bodies supplied by application resolvers. */
internal fun ArgumentBinder.withBodyValidation(
    parameter: MethodParameter,
    validator: BodyValidator?,
    executableValidatesBody: Boolean,
): ArgumentBinder {
    val stream = parameter.classifier == Flow::class
    val valueType = if (stream) parameter.type.arguments.singleOrNull()?.type?.classifier else parameter.classifier
    if (valueType == ByteArray::class || valueType == String::class || valueType == RequestBodyStream::class) return this
    if (!stream && executableValidatesBody) return this
    val bodyValidator = checkNotNull(validator) { "$parameter: add the hibernate-validator dependency to use @Valid" }
    return ArgumentBinder { request ->
        val value = bind(request)
        when {
            value == null || value === ArgumentBinder.Missing -> value
            stream -> (value as Flow<*>).withIndex().map { (index, item) ->
                if (item != null) bodyValidator.checkBody(item, index + 1)
                item
            }
            else -> value.also { bodyValidator.checkBody(it) }
        }
    }
}

private fun BodyValidator.checkBody(value: Any, record: Int? = null) {
    val errors = validate(value)
    if (errors.isNotEmpty()) {
        throw ValidationException(if (record == null) errors else errors.map { FieldError("[$record].${it.field}", it.message) })
    }
}
