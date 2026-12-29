package com.example.openjoc

/**
 * Drop-in JNI surface aligned with `chyinan/OpenJOC` (`openjoc-api` C ABI).
 *
 * When a compiled `libopenjoc.so` (Rust/C-ABI Android cross-build from github.com/chyinan/OpenJOC)
 * is bundled under `app/src/main/jniLibs/<abi>/`, [backendMode] switches to
 * [OpenJocBackendMode.NATIVE_JNI] automatically. Otherwise the app runs on the bundled
 * pure-Kotlin clean-room E-AC-3 JOC bitstream parser + spatial synthesizer so decoding and
 * HRTF binaural rendering work immediately without requiring NDK compilation.
 */
object OpenJocNativeBridge {
  val isNativeLibraryLoaded: Boolean = tryLoadNativeLibrary()

  val backendMode: OpenJocBackendMode
    get() =
      if (isNativeLibraryLoaded) OpenJocBackendMode.NATIVE_JNI
      else OpenJocBackendMode.KOTLIN_CLEAN_ROOM

  private fun tryLoadNativeLibrary(): Boolean {
    return try {
      System.loadLibrary("openjoc")
      true
    } catch (_: UnsatisfiedLinkError) {
      false
    } catch (_: SecurityException) {
      false
    }
  }

  /** Versioned OpenJOC C-ABI handle lifecycle (mirrors openjoc_api.h). */
  external fun nativeGetAbiVersion(): Int
  external fun nativeCreateDecoder(sampleRateHz: Int, hrtfProfileIndex: Int): Long
  external fun nativeSetHeadPose(handle: Long, yawDeg: Float, pitchDeg: Float, rollDeg: Float)
  external fun nativeDecodeEac3Frame(
    handle: Long,
    inputFrame: ByteArray,
    inputLength: Int,
    outBinauralStereoInterleaved: FloatArray,
  ): Int
  external fun nativeDestroyDecoder(handle: Long)
}
