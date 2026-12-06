package com.NeuroIndex.parser.config;

import com.NeuroIndex.auth.services.JwtService;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

@Configuration
@Import(JwtService.class)
public class JwtConfiguration {
}
