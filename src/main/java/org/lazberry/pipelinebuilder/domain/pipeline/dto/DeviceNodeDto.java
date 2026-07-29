package org.lazberry.pipelinebuilder.domain.pipeline.dto;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class DeviceNodeDto {
    private String id;
    private String name;
    private String type;
    private String icon;
    private String ip;
    private String conn;
    private double distance; // meters
    private int rssi; // dBm
    private long latency; // ms
    private String status;
    private boolean active;
}
