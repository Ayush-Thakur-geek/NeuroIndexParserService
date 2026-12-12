package com.NeuroIndex.parser.dtos;

import com.NeuroIndex.entity.enums.LlmTypes;
import lombok.*;
import org.springframework.web.multipart.MultipartFile;

@Builder
@AllArgsConstructor
@NoArgsConstructor
@Getter
@Setter
public class ExtensionFileDTO {
    private String email;
    private LlmTypes llmType;
    private MultipartFile multipartFile;
}
