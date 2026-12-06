package com.NeuroIndex.parser.service;

import jakarta.servlet.http.HttpServletRequest;

public interface HandlingJwtValidationService {
    public Boolean validateJwt(HttpServletRequest request);
}
