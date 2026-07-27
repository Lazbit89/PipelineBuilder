package org.lazberry.pipelinebuilder.domain.pipeline.dto;

import lombok.Builder;
import lombok.Getter;

import java.util.List;

/**
 * Sent via WebSocket to the frontend when the FIND_BUILD step completes.
 * The frontend displays these candidates as a checklist modal so the user
 * can pick the correct artifact (e.g. XmasLegacy.jar vs paper-xxx.jar).
 */
@Getter
@Builder
public class BuildCandidatesMessage {
    private Long pipelineId;
    /** Relative paths (from workspace root) of discovered artifact files */
    private List<String> candidates;
}
