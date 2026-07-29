package org.lazberry.pipelinebuilder.domain.pipeline.controller;

import lombok.RequiredArgsConstructor;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.DeviceNodeDto;
import org.lazberry.pipelinebuilder.domain.pipeline.service.DeviceDiscoveryService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/devices")
@RequiredArgsConstructor
public class DeviceDiscoveryController {

    private final DeviceDiscoveryService deviceDiscoveryService;

    @GetMapping("/scan")
    public ResponseEntity<List<DeviceNodeDto>> scanDevices() {
        List<DeviceNodeDto> devices = deviceDiscoveryService.scanLocalNetwork();
        return ResponseEntity.ok(devices);
    }
}
