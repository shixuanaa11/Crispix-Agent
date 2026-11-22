package com.jd.genie.controller;

import com.jd.genie.annotation.RequireMember;
import com.jd.genie.common.BaseResponse;
import com.jd.genie.common.ErrorCode;
import com.jd.genie.common.ResultUtils;
import com.jd.genie.data.Service.ConversationService;
import com.jd.genie.data.Service.PictureService;
import com.jd.genie.data.entity.Conversation;
import com.jd.genie.data.vo.AppDetailVo;
import com.jd.genie.data.vo.AppListItemVo;
import com.jd.genie.data.vo.CreateConversationVo;
import com.jd.genie.data.vo.PageResult;
import com.jd.genie.exception.BesinessException;
import com.jd.genie.model.req.AppGenReq;
import com.jd.genie.service.AppDetailService;
import com.jd.genie.service.PermissionService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

/**
 * 智能体项目类
 */
@Slf4j
@RestController
@RequestMapping("/app")
public class AppController {
    @Autowired
    private PictureService pictureService;

    @Autowired
    private ConversationService conversationService;

    @Autowired
    private AppDetailService appDetailService;

    @Autowired
    private PermissionService permissionService;

    /**
     * 创建项目接口，用户发送创建项目，返回各种参数
     * @param appGenReq
     * @param request HTTP请求对象，用于获取登录用户信息
     * @return
     */
    @PostMapping("/gen")
    @RequireMember(name = "创建项目接口")
    public BaseResponse<CreateConversationVo> CreateProject(
            @RequestBody AppGenReq appGenReq,
            HttpServletRequest request) {
        // 获取当前登录用户ID（由AuthInterceptor设置）
        String userId = (String) request.getAttribute("userId");
        if (userId == null || userId.isEmpty()) {
            throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
        }

        // 获取用户上传的文件id列表
        List<String> fileIds = appGenReq.getFileId();
        // 用户提问的消息
        String query = appGenReq.getQuery();
        // 用户智能体模式选择
        Integer deepThink = appGenReq.getDeepThink();

        // 获取图片url（仅在有附件时查询数据库）
        List<String> initialImages;
        if (fileIds != null && !fileIds.isEmpty()) {
            initialImages = pictureService.getImageUrlsByFileIds(fileIds);
        } else {
            // 用户只发了文字，没有上传附件
            initialImages = new ArrayList<>();
        }
        
        // 保存到项目数据库里面（直接存fileId，不再转换为URL）
        String id = conversationService.createConversation(userId, query, fileIds, deepThink, appGenReq.getToolIds(), appGenReq.getSkillIds());
        // 构建返回参数，返回结果
        CreateConversationVo createConversationVo = CreateConversationVo.builder()
                .url(initialImages)
                .query(query)
                .appId(id)
                .deepthink(deepThink)
                .toolIds(appGenReq.getToolIds())
                .build();
        return ResultUtils.success(createConversationVo);
    }

    /**
     * 根据用户ID分页查询项目列表
     * GET /app/list?current=1&size=10
     *
     * @param current 当前页码（从1开始，默认为1）
     * @param size 每页大小（默认为10）
     * @param request HTTP请求对象，用于获取登录用户信息
     * @return 分页的项目列表
     */
    @GetMapping("/list")
    public BaseResponse<PageResult<AppListItemVo>> getProjectList(
            @RequestParam(value = "current", required = false, defaultValue = "1") Long current,
            @RequestParam(value = "size", required = false, defaultValue = "10") Long size,
            HttpServletRequest request) {
        // 获取当前登录用户ID（由AuthInterceptor设置）
        String userId = (String) request.getAttribute("userId");
        if (userId == null || userId.isEmpty()) {
            throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
        }

        // 查询该用户的项目列表
        PageResult<AppListItemVo> result = conversationService.getProjectsByUserId(userId, current, size);
        return ResultUtils.success(result);
    }

    /**
     * 获取项目详情（初始化信息 + 状态 + 历史消息）
     * GET /app/detail?appId=xxx
     *
     * 说明：该接口为"聚合型接口"，具体拼装规则（init/initStatus/messages）在 Service 层实现，
     * Controller 仅负责路由、入参接收、统一返回包装，避免 Controller 过度膨胀。
     *
     * 权限说明：
     * - 用户只能查看自己创建的项目（userId必须一致）
     * - 管理员可以查看任意项目
     */
    @GetMapping("/detail")
    public BaseResponse<AppDetailVo> getProjectDetail(
            @RequestParam("appId") String appId,
            HttpServletRequest request) {
        // 获取当前登录用户ID（由AuthInterceptor设置）
        String currentUserId = (String) request.getAttribute("userId");
        if (currentUserId == null || currentUserId.isEmpty()) {
            throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
        }

        // 查询项目信息
        Conversation conversation = conversationService.getById(appId);
        if (conversation == null) {
            throw new BesinessException(ErrorCode.OPERATION_ERROR, "项目不存在");
        }

        // 权限校验：用户必须和项目的userId一致，或者当前用户是管理员
        String projectUserId = conversation.getUserId();
        boolean isAdmin = permissionService.isAdmin(currentUserId);
        
        if (!isAdmin && !currentUserId.equals(projectUserId)) {
            log.warn("用户无权限查看项目: currentUserId={}, projectUserId={}, appId={}", 
                    currentUserId, projectUserId, appId);
            throw new BesinessException(ErrorCode.NO_PERMISSION, "无权限查看该项目");
        }

        // 获取项目详情
        AppDetailVo vo = appDetailService.getProjectDetail(appId);
        return ResultUtils.success(vo);
    }
}
