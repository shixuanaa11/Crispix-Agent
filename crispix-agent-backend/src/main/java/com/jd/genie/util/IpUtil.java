package com.jd.genie.util;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

/**
 * IP地址获取工具类
 * 支持多种代理场景：Nginx、Apache、负载均衡器等
 */
@Slf4j
public class IpUtil {
    
    /**
     * 获取客户端真实IP地址
     * 
     * 优先级顺序：
     * 1. X-Forwarded-For（第一个IP，可能是多个IP用逗号分隔）
     * 2. X-Real-IP
     * 3. Proxy-Client-IP
     * 4. WL-Proxy-Client-IP
     * 5. HTTP_CLIENT_IP
     * 6. HTTP_X_FORWARDED_FOR
     * 7. request.getRemoteAddr()（直接连接的IP）
     * 
     * @param request HTTP请求
     * @return 客户端IP地址
     */
    public static String getClientIp(HttpServletRequest request) {
        if (request == null) {
            return "unknown";
        }
        
        String ip = null;
        
        // 1. 尝试从 X-Forwarded-For 获取（最常见的代理头）
        // 格式：X-Forwarded-For: client, proxy1, proxy2
        // 取第一个IP（客户端真实IP）
        ip = request.getHeader("X-Forwarded-For");
        if (isValidIp(ip)) {
            // 如果包含多个IP，取第一个
            if (ip.contains(",")) {
                ip = ip.split(",")[0].trim();
            }
            return ip;
        }
        
        // 2. 尝试从 X-Real-IP 获取（Nginx常用）
        ip = request.getHeader("X-Real-IP");
        if (isValidIp(ip)) {
            return ip;
        }
        
        // 3. 尝试从 Proxy-Client-IP 获取（Apache代理）
        ip = request.getHeader("Proxy-Client-IP");
        if (isValidIp(ip)) {
            return ip;
        }
        
        // 4. 尝试从 WL-Proxy-Client-IP 获取（WebLogic代理）
        ip = request.getHeader("WL-Proxy-Client-IP");
        if (isValidIp(ip)) {
            return ip;
        }
        
        // 5. 尝试从 HTTP_CLIENT_IP 获取
        ip = request.getHeader("HTTP_CLIENT_IP");
        if (isValidIp(ip)) {
            return ip;
        }
        
        // 6. 尝试从 HTTP_X_FORWARDED_FOR 获取
        ip = request.getHeader("HTTP_X_FORWARDED_FOR");
        if (isValidIp(ip)) {
            if (ip.contains(",")) {
                ip = ip.split(",")[0].trim();
            }
            return ip;
        }
        
        // 7. 最后使用 request.getRemoteAddr()
        ip = request.getRemoteAddr();
        
        // 处理IPv6的本地地址
        if ("0:0:0:0:0:0:0:1".equals(ip) || "::1".equals(ip)) {
            ip = "127.0.0.1";
        }
        
        return ip != null ? ip : "unknown";
    }
    
    /**
     * 验证IP地址是否有效
     * @param ip IP地址
     * @return true-有效，false-无效
     */
    private static boolean isValidIp(String ip) {
        if (!StringUtils.hasText(ip)) {
            return false;
        }
        
        String lowerIp = ip.toLowerCase().trim();
        
        // 排除无效值
        if ("unknown".equals(lowerIp) || "localhost".equals(lowerIp)) {
            return false;
        }
        
        // 允许所有其他IP（包括内网IP和公网IP）
        // 因为有些场景需要记录内网IP（如本地开发、内网访问等）
        return true;
    }
    
    /**
     * 判断是否为内网IP
     * @param ip IP地址
     * @return true-内网IP，false-公网IP
     */
    public static boolean isInternalIp(String ip) {
        if (!StringUtils.hasText(ip)) {
            return false;
        }
        
        return ip.startsWith("127.") ||
               ip.startsWith("192.168.") ||
               ip.startsWith("10.") ||
               (ip.startsWith("172.") && isPrivate172Ip(ip));
    }
    
    /**
     * 判断是否为172.16.0.0 - 172.31.255.255的内网IP
     */
    private static boolean isPrivate172Ip(String ip) {
        if (!ip.startsWith("172.")) {
            return false;
        }
        
        try {
            String[] parts = ip.split("\\.");
            if (parts.length >= 2) {
                int second = Integer.parseInt(parts[1]);
                return second >= 16 && second <= 31;
            }
        } catch (Exception e) {
            // 忽略解析错误
        }
        
        return false;
    }
    
    /**
     * 获取客户端IP（排除内网IP，只返回公网IP）
     * 适用于需要获取真实公网IP的场景
     */
    public static String getPublicIp(HttpServletRequest request) {
        String ip = getClientIp(request);
        
        // 如果是内网IP，尝试从其他头获取
        if (isInternalIp(ip)) {
            // 再次尝试从X-Forwarded-For获取（可能包含多个IP）
            String xForwardedFor = request.getHeader("X-Forwarded-For");
            if (StringUtils.hasText(xForwardedFor)) {
                String[] ips = xForwardedFor.split(",");
                for (String candidateIp : ips) {
                    candidateIp = candidateIp.trim();
                    if (!isInternalIp(candidateIp) && !"unknown".equalsIgnoreCase(candidateIp)) {
                        return candidateIp;
                    }
                }
            }
        }
        
        return ip;
    }
}

