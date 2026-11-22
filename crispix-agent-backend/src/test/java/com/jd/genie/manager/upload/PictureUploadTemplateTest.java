package com.jd.genie.manager.upload;

import com.jd.genie.model.response.UploadPictureResult;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.Scanner;

import static org.junit.jupiter.api.Assertions.*;
@SpringBootTest
@Slf4j
class PictureUploadTemplateTest {


    @Test
    void test() {
        Scanner sc = new Scanner(System.in);
        System.out.print("请输入n(n>1)：");
        int n = sc.nextInt();

        // ② 方法调用：用变量接收返回值
        int result = getSum(n);

        System.out.println("1~" + n + "之间的数据和为：" + result);
    }
    // ① 方法定义：参数 int n，返回值类型 int
    public static int getSum(int n) {
        int sum = 0;
        for (int i = 1; i <= n; i++) {
            sum += i;
        }
        return sum;
    }

}
