package com.NeuroIndex.parser.service;

import com.NeuroIndex.parser.dtos.ExtensionFileDTO;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

public interface ExtensionFileIngestionService {
    public String parseConversationFile(ExtensionFileDTO dto) throws IOException;
}
