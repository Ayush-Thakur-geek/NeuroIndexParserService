package com.NeuroIndex.parser.service.impl;

import com.NeuroIndex.auth.services.JwtService;
import com.NeuroIndex.parser.service.HandlingJwtValidationService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class HandlingJwtValidationServiceImpl implements HandlingJwtValidationService {
    private final JwtService jwtService;
    @Override
    public Boolean validateJwt(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return false;
        }
        String token = null;
        for (Cookie cookie : cookies) {
            if (cookie.getName().equals("JwtToken")) {
                token = cookie.getValue();
            }
        }
        if (token == null) {
            return false;
        }
        if (!jwtService.validateTokenForOtherServices(token)) {
            return false;
        }
        return true;
    }
}
