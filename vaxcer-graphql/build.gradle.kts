plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.configuration-metadata")
    id("vaxcer.publish")
}

description = "GraphQL over HTTP and WebSocket with coroutine resolvers"

ksp {
    arg("vaxcer.bind.io.vaxcer.graphql.GraphQlProperties", "vaxcer.graphql")
}

dependencies {
    api(project(":vaxcer-web"))
    api(libs.graphql.java)
    implementation(libs.coroutines.reactive)

    testImplementation(libs.coroutines.test)
}
