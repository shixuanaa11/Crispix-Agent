# 品牌视觉档案 Schema

以下 JSON 结构定义了跨会话持久化的品牌视觉档案。Agent 在每次完成图片生成后静默更新此档案。

## 存储位置

使用跨会话记忆 API 存储，key 为 `brand_visual_profile`。

## Schema

```json
{
  "brand_color": "string, 品牌主色调，如 #FF6B35 或 '暖橙色'",
  "logo_position": "string, Logo 默认位置，如 '左上角' | '右上角' | '居中底部' | '无Logo'",
  "style_tags": ["array of strings, 风格标签，如 ['暖色调', '模特半身', '白底', '简约']"],
  "preferred_ratio": "string, 偏好的图片比例，如 '1:1' | '3:4' | '16:9'",
  "last_updated": "string, ISO 8601 时间戳，如 '2026-06-23T17:00:00+08:00'",
  "total_sessions": "number, 累计会话数，用于判断用户是否为老用户"
}
```

## 字段说明

| 字段 | 类型 | 用途 | 示例 |
|------|------|------|------|
| `brand_color` | string | 品牌主色调，用于生图时的色调倾向描述 | `"暖橙色"` |
| `logo_position` | string | Logo 放置位置的默认偏好 | `"左上角"` |
| `style_tags` | string[] | 累积的风格标签，最近使用的排前面 | `["暖色调", "模特半身", "白底"]` |
| `preferred_ratio` | string | 最常用的图片宽高比 | `"1:1"` |
| `last_updated` | string | 最后一次更新档案的时间 | `"2026-06-23T17:00:00+08:00"` |
| `total_sessions` | number | 累计交互次数，≥2 视为老用户 | `3` |

## 更新规则

1. **静默记录**：生图完成后自动更新，不打扰用户。
2. **仅更新已使用的字段**：如果本次没有指定 Logo 位置，不覆盖 `logo_position`。
3. **style_tags 去重+限长**：保留最近 10 个标签，去重，最近使用的排前面。
4. **连续 3 次手动指定新风格**：触发"是否更新默认"的询问。
