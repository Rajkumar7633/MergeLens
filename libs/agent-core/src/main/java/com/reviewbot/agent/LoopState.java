package com.reviewbot.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class LoopState {
    private int step;
    private int tokens;
    private boolean finished;
    private boolean exhausted;
    private boolean reducedConfidence;
    private List<String> transcript = new ArrayList<>();
    private Map<String, String> observations = new LinkedHashMap<>();
    private List<FindingDraft> findings = new ArrayList<>();

    public int getStep() { return step; }
    public void setStep(int step) { this.step = step; }
    public int getTokens() { return tokens; }
    public void setTokens(int tokens) { this.tokens = tokens; }
    public boolean isFinished() { return finished; }
    public void setFinished(boolean finished) { this.finished = finished; }
    public boolean isExhausted() { return exhausted; }
    public void setExhausted(boolean exhausted) { this.exhausted = exhausted; }
    public boolean isReducedConfidence() { return reducedConfidence; }
    public void setReducedConfidence(boolean reducedConfidence) { this.reducedConfidence = reducedConfidence; }
    public List<String> getTranscript() { return transcript; }
    public void setTranscript(List<String> transcript) { this.transcript = transcript; }
    public Map<String, String> getObservations() { return observations; }
    public void setObservations(Map<String, String> observations) { this.observations = observations; }
    public List<FindingDraft> getFindings() { return findings; }
    public void setFindings(List<FindingDraft> findings) { this.findings = findings; }

    public String renderTranscript() {
        return String.join("\n", transcript);
    }
}
