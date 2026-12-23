package me.sproot.patch

object NativeEngine {

    @JvmStatic
    external fun patch(
        inPath: String,
        outPath: String,
        managerUid: Int,
        jsonSink: String?,
        workdir: String?,
    ): Int

    @JvmStatic
    external fun engineVersion(): String
}
