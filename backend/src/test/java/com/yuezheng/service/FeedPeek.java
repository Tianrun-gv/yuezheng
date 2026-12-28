package com.yuezheng.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** 测试用：看包里不对外公开的东西。 */
@Component
public class FeedPeek {
    @Autowired
    private MaterialService materials;

    public int learnedCount(long clazz) {
        return materials.learned(clazz).size();
    }

    public static List<String> titles(String xml) throws Exception {
        return MaterialService.read(xml.getBytes(StandardCharsets.UTF_8)).stream().map(n -> n.getTitle() + " " + n.getPublishedOn()).toList();
    }
}
