package org.example.controller;

import lombok.extern.slf4j.Slf4j;
import org.example.service.UserService;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;
import java.sql.*;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

@Slf4j
@RestController
@RequestMapping("/user")
public class UserController {

    @Resource
    private UserService _userService;

    @GetMapping("/getUser")
    public String getUser() {
        var us = _userService.GetUserByIds(Set.of(1,2,3,4,5,6,7,8,9,10,11));
        log.debug(Arrays.toString(us.toArray()));

        // 业务逻辑
        return "ok";
    }

    @DeleteMapping("/delete/{id}")
    public String deleteUser(@PathVariable Long id) {
        // 业务逻辑
        return "ok";
    }




}
