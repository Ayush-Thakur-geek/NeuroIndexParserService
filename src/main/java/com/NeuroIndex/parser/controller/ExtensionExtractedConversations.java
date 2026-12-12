package com.NeuroIndex.parser.controller;

import com.NeuroIndex.parser.dtos.ExtensionFileDTO;
import com.NeuroIndex.parser.service.ExtensionFileIngestionService;
import com.NeuroIndex.parser.service.HandlingJwtValidationService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

@RestController
@RequestMapping("/beta/v1/extension-file-ingestion")
@RequiredArgsConstructor
public class ExtensionExtractedConversations {

    private final HandlingJwtValidationService handlingJwtValidationService;
    private final ExtensionFileIngestionService extensionFileIngestionService;


    @PostMapping(
            value="/conversation",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE
    )
    public ResponseEntity<String> ingestTheExtensionFile(
            @ModelAttribute ExtensionFileDTO extensionFile,
            HttpServletRequest request
    ) {
        try {
            if (!handlingJwtValidationService.validateJwt(request)) {
                return new ResponseEntity<>(HttpStatus.UNAUTHORIZED);
            }
            extensionFileIngestionService.parseConversationFile(extensionFile);
            return ResponseEntity.ok("OK");
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
