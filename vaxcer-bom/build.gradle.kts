plugins {
    `java-platform`
    id("vaxcer.coordinates")
    id("vaxcer.publish")
}

description = "Version constraints for vaxcer libraries"

// Use the publication convention as the source of truth, regardless of project evaluation order.
val bom = project
rootProject.subprojects.filter { it != bom }.forEach { library ->
    library.pluginManager.withPlugin("vaxcer.publish") {
        bom.dependencies.constraints.add("api", bom.dependencies.project(mapOf("path" to library.path)))
    }
}
