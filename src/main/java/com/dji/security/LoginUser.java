package com.dji.security;

import lombok.Data;

@Data
public class LoginUser {
    private Long id;
    private String username;
    private String name;
    private String tokenUid;
}
