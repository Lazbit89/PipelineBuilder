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

    // SSH / Network Transfer Config (Pro Tier)
    private String sshHost;
    private Integer sshPort;
    private String sshUser;
    private String sshPassword;
    private String sshRemotePath;

    // Bluetooth P2P (Pro Tier)
    private String p2pDeviceId;
}
