@file:Suppress("unused")
package dji.sdk.keyvalue.key

import dji.sdk.keyvalue.value.common.ComponentIndexType

/** Stub for DJI MSDK V5 */
object KeyTools {
    fun <T> createKey(key: T, componentIndex: ComponentIndexType? = null): Any = key as Any
    fun <T> createKey(key: T): Any = key as Any
}
