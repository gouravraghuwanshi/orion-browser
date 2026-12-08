package app.ember.browser.adblock

/** JNI bindings to rust/adblock-jni (Brave adblock-rust). Handles are opaque native pointers. */
object AdblockNative {
    init {
        System.loadLibrary("ember_adblock")
    }

    @JvmStatic external fun createFromLists(lists: Array<String>): Long
    @JvmStatic external fun deserialize(data: ByteArray): Long
    @JvmStatic external fun serialize(handle: Long): ByteArray
    @JvmStatic external fun destroy(handle: Long)

    /** 0 = allow, 1 = block */
    @JvmStatic external fun check(handle: Long, url: String, sourceUrl: String, type: String): Int

    /** JSON: {"hide":[], "exceptions":[], "generichide":bool, "script":""} */
    @JvmStatic external fun cosmetic(handle: Long, url: String): String

    /** JSON array of selectors */
    @JvmStatic external fun hiddenClassIdSelectors(handle: Long, classes: Array<String>, ids: Array<String>, exceptions: Array<String>): String
}
