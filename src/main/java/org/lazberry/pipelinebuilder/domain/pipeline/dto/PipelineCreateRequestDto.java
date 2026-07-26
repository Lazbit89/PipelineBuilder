package org.lazberry.pipelinebuilder.domain.pipeline.dto;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.lazberry.pipelinebuilder.domain.user.domain.BuildToolType;
import org.lazberry.pipelinebuilder.domain.user.domain.TransferStrategy;

@Getter
@Setter
@NoArgsConstructor
public class PipelineCreateRequestDto {
    private String name;
    private String repositoryUrl;
    private String branch;
    private BuildToolType buildToolType;
    private TransferStrategy transferStrategy;
    private String localMovePath;
}
