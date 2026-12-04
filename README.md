# DogServerCore 2.0.0

Modular Gradle source for the Big Dog Minecraft server core. The modules build one plugin JAR.

This repository contains the source and build definitions, not server data, runtime libraries, historical evidence, or the compiled plugin. The Gradle Wrapper JAR is included. Full plugin builds require JDK 25 and the pinned Paper/plugin API JARs at the paths in build.gradle and the two migration dependency locks. The current build settings point to D:/Java/25; adjust these local paths on another machine. Legacy acceptance tasks also require local reference fixtures and are not a standalone clean-checkout CI suite.

The source snapshot corresponds to local release commit cce428c1b1ea572b93ca85d1881b70c29dfaa8b7.