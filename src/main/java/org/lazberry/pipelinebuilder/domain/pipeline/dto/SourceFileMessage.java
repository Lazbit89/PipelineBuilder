package org.lazberry.pipelinebuilder.domain.pipeline.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * WebSocket message sent over /topic/pipeline/{id}/source
 * Contains the content of a source file being compiled, streamed to the frontend
 * for the "code viewer" live animation.
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class SourceFileMessage {
    private Long pipelineId;
    /** Short filename, e.g. "MainActivity.kt" */
    private String filename;
    /** Full relative path inside the repo, e.g. "app/src/main/kotlin/..." */
    private String relativePath;
    /** Language hint for syntax coloring, e.g. "kotlin", "java", "groovy" */
    private String language;
    /** All lines in the file */
    private List<String> lines;
    /** Total number of source files found */
    private int totalFiles;
    /** 1-based index of this file */
    private int currentFileIndex;
}
