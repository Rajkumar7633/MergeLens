package com.reviewbot.common.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "finding_evidence")
public class FindingEvidenceEntity {
    @Id
    private UUID id;
    @Column(name = "finding_id", nullable = false)
    private UUID findingId;
    @Column(nullable = false)
    private String kind;
    @Column(nullable = false)
    private String snippet;
    private String file;
    @Column(name = "line_start")
    private Integer lineStart;
    @Column(name = "line_end")
    private Integer lineEnd;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getFindingId() { return findingId; }
    public void setFindingId(UUID findingId) { this.findingId = findingId; }
    public String getKind() { return kind; }
    public void setKind(String kind) { this.kind = kind; }
    public String getSnippet() { return snippet; }
    public void setSnippet(String snippet) { this.snippet = snippet; }
    public String getFile() { return file; }
    public void setFile(String file) { this.file = file; }
    public Integer getLineStart() { return lineStart; }
    public void setLineStart(Integer lineStart) { this.lineStart = lineStart; }
    public Integer getLineEnd() { return lineEnd; }
    public void setLineEnd(Integer lineEnd) { this.lineEnd = lineEnd; }
}
