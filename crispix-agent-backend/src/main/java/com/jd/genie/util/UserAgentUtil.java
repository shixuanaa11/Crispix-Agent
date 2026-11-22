package com.jd.genie.util;

import lombok.Data;
import org.springframework.util.StringUtils;

/**
 * User-Agent解析工具
 */
public class UserAgentUtil {
    
    @Data
    public static class UserAgentInfo {
        private String deviceType;
        private String browser;
        private String os;
    }
    
    public static UserAgentInfo parse(String userAgent) {
        UserAgentInfo info = new UserAgentInfo();
        
        if (!StringUtils.hasText(userAgent)) {
            return info;
        }
        
        String ua = userAgent.toLowerCase();
        
        // 设备类型
        if (ua.contains("mobile") || ua.contains("android") || ua.contains("iphone")) {
            info.setDeviceType("Mobile");
        } else if (ua.contains("tablet") || ua.contains("ipad")) {
            info.setDeviceType("Tablet");
        } else {
            info.setDeviceType("PC");
        }
        
        // 浏览器
        if (ua.contains("chrome") && !ua.contains("edg")) {
            info.setBrowser("Chrome");
        } else if (ua.contains("safari") && !ua.contains("chrome")) {
            info.setBrowser("Safari");
        } else if (ua.contains("firefox")) {
            info.setBrowser("Firefox");
        } else if (ua.contains("edg")) {
            info.setBrowser("Edge");
        } else if (ua.contains("msie") || ua.contains("trident")) {
            info.setBrowser("IE");
        } else {
            info.setBrowser("Unknown");
        }
        
        // 操作系统
        if (ua.contains("windows")) {
            info.setOs("Windows");
        } else if (ua.contains("mac")) {
            info.setOs("macOS");
        } else if (ua.contains("linux")) {
            info.setOs("Linux");
        } else if (ua.contains("android")) {
            info.setOs("Android");
        } else if (ua.contains("ios") || ua.contains("iphone") || ua.contains("ipad")) {
            info.setOs("iOS");
        } else {
            info.setOs("Unknown");
        }
        
        return info;
    }
}

