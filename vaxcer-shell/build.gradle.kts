plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.publish")
}

description = "Interactive shell and command-line execution for Vaxcer applications"

dependencies {
    api(project(":vaxcer"))
    implementation(libs.jline.reader)
    runtimeOnly(libs.jline.terminal.ffm)
    testImplementation(libs.coroutines.test)
}
