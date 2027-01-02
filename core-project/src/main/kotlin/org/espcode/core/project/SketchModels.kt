package org.espcode.core.project

import kotlinx.serialization.Serializable
import java.nio.file.Path

data class SketchFile(
    val name: String,
    val path: Path,
    val isMainSketch: Boolean
)

data class SketchProject(
    val name: String,
    val directory: Path,
    val mainFile: SketchFile,
    val files: List<SketchFile>,
    val boardId: String,
    val boardConfig: BoardConfigOptions = BoardConfigOptions()
)

@Serializable
data class SketchMetadata(
    val boardId: String,
    val boardConfig: BoardConfigOptions = BoardConfigOptions()
)

enum class SketchTemplate(
    val displayName: String,
    val defaultCode: String
) {
    BLINK(
        displayName = "Blink LED",
        defaultCode = """
            #include <Arduino.h>

            #ifndef LED_BUILTIN
            #define LED_BUILTIN 2
            #endif

            void setup() {
              pinMode(LED_BUILTIN, OUTPUT);
              Serial.begin(115200);
              Serial.println("EspCode Blink ready");
            }

            void loop() {
              digitalWrite(LED_BUILTIN, HIGH);
              delay(500);
              digitalWrite(LED_BUILTIN, LOW);
              delay(500);
            }
        """.trimIndent() + "\n"
    ),
    SERIAL_HELLO(
        displayName = "Serial Hello",
        defaultCode = """
            #include <Arduino.h>

            void setup() {
              Serial.begin(115200);
              delay(500);
              Serial.println("Hello from EspCode!");
            }

            void loop() {
              Serial.printf("Uptime: %lu ms\n", millis());
              delay(1000);
            }
        """.trimIndent() + "\n"
    )
}

object SketchNameValidator {
    private val SKETCH_NAME_REGEX = Regex("^[A-Za-z][A-Za-z0-9_\\-]{0,63}$")
    private val SOURCE_FILE_REGEX = Regex("^[A-Za-z0-9_][A-Za-z0-9_.\\-]{0,63}\\.(ino|h|hpp|c|cpp)$")

    fun validateSketchName(name: String) {
        require(SKETCH_NAME_REGEX.matches(name)) {
            "Invalid sketch name '$name': must start with a letter and contain only letters, digits, '_' or '-' (max 64 chars)."
        }
    }

    fun validateSourceFileName(fileName: String) {
        require(!fileName.contains('/') && !fileName.contains('\\') && !fileName.contains("..")) {
            "Invalid file name '$fileName': path separators and '..' are not allowed."
        }
        require(SOURCE_FILE_REGEX.matches(fileName)) {
            "Invalid file name '$fileName': must end with .ino, .h, .hpp, .c, or .cpp."
        }
    }
}
