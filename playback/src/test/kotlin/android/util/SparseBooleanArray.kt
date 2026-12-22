package android.util

// 仅供 JVM 单测中的 Media3 FlagSet 使用，按键升序提供真实的命令集合。
class SparseBooleanArray {
    private val entries = sortedMapOf<Int, Boolean>()

    fun put(key: Int, value: Boolean) { entries[key] = value }
    fun append(key: Int, value: Boolean) = put(key, value)
    fun delete(key: Int) { entries.remove(key) }
    fun get(key: Int): Boolean = entries[key] ?: false
    fun size(): Int = entries.size
    fun keyAt(index: Int): Int = entries.keys.elementAt(index)
}
