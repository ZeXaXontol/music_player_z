#include <jni.h>

#include <vector>

#include "analyzer/mel_spectrogram.h"

extern "C" {

JNIEXPORT jfloatArray JNICALL
Java_com_music_bitchord_playback_smart_WhisperSpectrogram_nativeCompute(
    JNIEnv* env,
    jclass,
    jfloatArray samples,
    jdouble sample_rate) {
  if (samples == nullptr) return nullptr;
  const jsize count = env->GetArrayLength(samples);
  std::vector<float> input(static_cast<size_t>(count));
  if (count > 0) env->GetFloatArrayRegion(samples, 0, count, input.data());

  const bitchord::smart::WhisperMel mel =
      bitchord::smart::ComputeWhisperLogMel(input, sample_rate);
  const jsize produced = static_cast<jsize>(mel.values.size());
  jfloatArray result = env->NewFloatArray(produced);
  if (result == nullptr) return nullptr;
  if (produced > 0) env->SetFloatArrayRegion(result, 0, produced, mel.values.data());
  return result;
}

JNIEXPORT jint JNICALL
Java_com_music_bitchord_playback_smart_WhisperSpectrogram_nativeFrameCount(
    JNIEnv*,
    jclass) {
  return static_cast<jint>(bitchord::smart::kWhisperFrames);
}

JNIEXPORT jint JNICALL
Java_com_music_bitchord_playback_smart_WhisperSpectrogram_nativeMelCount(
    JNIEnv*,
    jclass) {
  return static_cast<jint>(bitchord::smart::kWhisperMels);
}

JNIEXPORT jint JNICALL
Java_com_music_bitchord_playback_smart_WhisperSpectrogram_nativeSampleRate(
    JNIEnv*,
    jclass) {
  return static_cast<jint>(bitchord::smart::kWhisperSampleRate);
}

}  // extern "C"
