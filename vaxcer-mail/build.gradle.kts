plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.configuration-metadata")
    id("vaxcer.publish")
}

description = "SMTP mail sending for vaxcer applications"

ksp {
    arg("vaxcer.bind.io.vaxcer.mail.MailProperties", "vaxcer.mail")
}

dependencies {
    api(project(":vaxcer-core"))
    implementation(project(":vaxcer-runtime"))
    implementation(project(":vaxcer-web"))
    implementation(libs.jakarta.mail.api)
    runtimeOnly(libs.angus.mail)
}
