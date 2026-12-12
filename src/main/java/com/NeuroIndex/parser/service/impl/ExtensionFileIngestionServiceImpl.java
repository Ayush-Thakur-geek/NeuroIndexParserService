package com.NeuroIndex.parser.service.impl;

import com.NeuroIndex.entity.enums.LlmTypes;
import com.NeuroIndex.entity.models.User;
import com.NeuroIndex.parser.dtos.ExtensionFileDTO;
import com.NeuroIndex.parser.repositories.UserRepo;
import com.NeuroIndex.parser.service.ExtensionFileIngestionService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

@Service
@RequiredArgsConstructor
public class ExtensionFileIngestionServiceImpl implements ExtensionFileIngestionService {
    private final UserRepo userRepo;
    @Override
    public String parseConversationFile(ExtensionFileDTO dto) throws IOException {
        LlmTypes llm = dto.getLlmType();
        User user = userRepo.getUserByEmail(dto.getEmail());
        if (llm.equals(LlmTypes.CLAUDE)) handleClaude(user, dto.getMultipartFile());
        return "";
    }

    private void handleClaude(User user, MultipartFile file) throws IOException {

    }
}
