package com.itops.ticket.dto;

import lombok.Data;

@Data
public class LoginResponse {

    private String token;

    private String tokenType;

    /** 过期时间（秒） */
    private Long expiresIn;

    private UserVO user;
}
