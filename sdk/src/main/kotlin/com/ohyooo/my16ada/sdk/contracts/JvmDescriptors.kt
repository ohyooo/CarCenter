
package com.ohyooo.my16ada.sdk.contracts


public data class JvmType(
    val descriptor: String,
    val kotlinType: String,
    val kind: JvmKind,
    val dimensions: Int
)

public enum class JvmKind { PRIMITIVE, REFERENCE, ARRAY }

public data class MethodSignature(val arguments: List<JvmType>, val returns: JvmType)


public object JvmDescriptors {
    public fun parseMethod(descriptor: String): MethodSignature {
        require(descriptor.startsWith("(")) { "Expected a method descriptor" }
        val cursor = Cursor(descriptor, 1)
        val arguments = ArrayList<JvmType>()
        while (cursor.position < descriptor.length && descriptor[cursor.position] != ')') {
            arguments.add(cursor.readType(false))
        }
        require(cursor.position < descriptor.length && descriptor[cursor.position] == ')') { "Missing ')'" }
        cursor.position++
        val result = cursor.readType(true)
        require(cursor.position == descriptor.length) { "Trailing descriptor content" }
        return MethodSignature(arguments.toList(), result)
    }

    public fun parseField(descriptor: String): JvmType {
        val cursor = Cursor(descriptor, 0)
        val result = cursor.readType(false)
        require(cursor.position == descriptor.length) { "Trailing field descriptor content" }
        return result
    }

    private class Cursor(val text: String, var position: Int) {
        fun readType(allowVoid: Boolean): JvmType {
            val start = position
            var dimensions = 0
            while (position < text.length && text[position] == '[') {
                dimensions++
                position++
            }
            require(position < text.length) { "Truncated type descriptor" }
            val token = text[position++]
            val primitive = when (token) {
                'V' -> "Unit"
                'Z' -> "Boolean"
                'B' -> "Byte"
                'S' -> "Short"
                'C' -> "Char"
                'I' -> "Int"
                'J' -> "Long"
                'F' -> "Float"
                'D' -> "Double"
                else -> null
            }
            val name: String
            if (primitive != null) {
                require(token != 'V' || (allowVoid && dimensions == 0)) { "Void is valid only as a return type" }
                name = primitive
            } else {
                require(token == 'L') { "Invalid type descriptor token" }
                val end = text.indexOf(';', position)
                require(end > position) { "Unterminated or empty reference descriptor" }
                name = text.substring(position, end).replace('/', '.').replace('$', '.')
                position = end + 1
            }
            var display = name
            var remaining = dimensions
            if (dimensions > 0 && primitive != null) {
                display += "Array"
                remaining--
            }
            while (remaining-- > 0) display = "Array<$display>"
            return JvmType(text.substring(start, position), display,
                if (dimensions > 0) JvmKind.ARRAY else if (primitive != null) JvmKind.PRIMITIVE else JvmKind.REFERENCE,
                dimensions)
        }
    }
}
