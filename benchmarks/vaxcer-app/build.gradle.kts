plugins { id("vaxcer.kotlin-app") }
dependencies {
    implementation(project(":vaxcer"))
}
application { mainClass.set("bench.VaxcerBenchKt") }
