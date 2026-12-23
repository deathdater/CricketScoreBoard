package com.example.android.cricketscoreboard.ai;

/**
 * Pluggable inference adapter for an optional on-device quantized local language model
 * (e.g., MediaPipe LLM Inference / LiteRT quantized Gemma-2B-int4 or Phi-3-mini-int4).
 *
 * <p>Implementations must operate completely offline after model download, receive ONLY
 * verified match event context (never private account or club administration data),
 * and throw or return {@code null} on failure so {@link OfflineAiCommentaryEngine}
 * transparently falls back to its deterministic template engine.
 */
public interface LocalLlmInferenceAdapter {

    final class ModelRuntimeInfo {
        public final String modelId;
        public final String displayName;
        public final long sizeBytes;
        public final int minRamMb;
        public final boolean installed;
        public final String licenseSummary;

        public ModelRuntimeInfo(
                String modelId,
                String displayName,
                long sizeBytes,
                int minRamMb,
                boolean installed,
                String licenseSummary) {
            this.modelId = modelId;
            this.displayName = displayName;
            this.sizeBytes = sizeBytes;
            this.minRamMb = minRamMb;
            this.installed = installed;
            this.licenseSummary = licenseSummary;
        }
    }

    /**
     * Returns metadata about the configured local model (size, RAM requirement, install state).
     */
    ModelRuntimeInfo getRuntimeInfo();

    /**
     * Returns {@code true} when the local quantized model file is downloaded and ready for inference.
     */
    boolean isModelReady();

    /**
     * Generates a single concise cricket commentary line from a strictly factual prompt.
     * Must never invent runs, wickets, or umpire decisions outside the supplied prompt.
     */
    String generateOffline(String factualEventPrompt, String styleName) throws Exception;
}
