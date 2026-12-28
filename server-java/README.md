# Standalone Java 8 BYOA Server

Zero-framework standalone HTTP/1.1 + MessagePack server implementing the offline API engine for *Idola Phantasy Star Saga*.

## Dependencies

- JDK 8+
- [`org.json`](https://mvnrepository.com/artifact/org.json/json) (`json.jar`)

## Build & Run

```bash
mkdir -p build/classes
javac -encoding UTF-8 -cp lib/json.jar -d build/classes src/com/idola/offline/*.java

# Linux / macOS
java -cp build/classes:lib/json.jar com.idola.offline.DesktopMain <data_dir> <cache_dir> <save_dir> 8080

# Windows PowerShell
java -cp "build/classes;lib/json.jar" com.idola.offline.DesktopMain .\data .\android_cache .\save 8080
```
