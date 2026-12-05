plugins {
    `java-library`
}

// 纯 Java 领域模块：不产生 Kotlin 元数据，规避 Hilt 2.59 对 Kotlin 2.4 元数据的解析限制。
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
