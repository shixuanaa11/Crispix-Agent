package com.jd.genie.data.Service.impl;

import com.mybatisflex.spring.service.impl.ServiceImpl;
import com.jd.genie.data.entity.Tools;
import com.jd.genie.data.mapper.ToolsMapper;
import com.jd.genie.data.Service.ToolsService;
import org.springframework.stereotype.Service;

/**
 * 工具表 服务层实现。
 *
 * @author axuan
 */
@Service
public class ToolsServiceImpl extends ServiceImpl<ToolsMapper, Tools>  implements ToolsService{

}
