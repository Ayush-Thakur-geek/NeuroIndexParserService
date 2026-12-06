package com.NeuroIndex.parser;

import com.NeuroIndex.auth.repositories.UserRepository;
import com.NeuroIndex.auth.services.JwtService;
import com.NeuroIndex.parser.config.JwtConfiguration;
import com.NeuroIndex.parser.service.impl.HandlingJwtValidationServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class JwtConfigurationTests {
    @Test
    void registersLibraryServiceAndInjectsItIntoParser() {
        new ApplicationContextRunner()
                .withUserConfiguration(JwtConfiguration.class)
                .withBean(UserRepository.class, () -> mock(UserRepository.class))
                .withBean(HandlingJwtValidationServiceImpl.class)
                .withPropertyValues("jwt.secret=local-test-signing-key-at-least-32-bytes", "jwt.expiry=3600")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(JwtService.class);
                    assertThat(context.getBean(JwtService.class).validateTokenForOtherServices("invalid"))
                            .isFalse();
                    assertThat(context.getBean(HandlingJwtValidationServiceImpl.class)
                            .validateJwt(new MockHttpServletRequest())).isFalse();
                });
    }
}
