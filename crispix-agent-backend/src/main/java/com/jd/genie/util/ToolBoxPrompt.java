package com.jd.genie.util;

/**
 * crispix_tool BOX工具箱提示词
 */
public class ToolBoxPrompt {
    /**
     * 产品精修
     */
    public static final String PRODUCT_REFINEMENT_PROMPT = "产品精修，置于纯净的纯白背景上。正视图，平视视角，3D渲染，精准还原产品颜色，增强其科技感与高级感。极致展见材质质感(如金属的拉丝/磨砂感，塑料的细腻触感)。清除所有指纹，灰尘与瑕疵，让产品看起来崭新，洁净。光线均匀无明显杂乱阴影，符合电商主图标准，主体突出。";

    /**
     * 角色设定图（banana pro）
     */
    public static final String CHARACTER_SETTING_SHEET_PROMPT = "你是一位顶尖的游戏与动漫概念美术设计大师，擅长制作详尽的角色设定图。你具备“像素级拆解”的能力，能够透视角色的穿着层级、捕捉微表情变化，并将与其相关的物品具象化还原。任务目标\n" + "根据用户提供的主体形象，生成一张“全景式角色深度概念分解图”。该图需包含中心人物全身立绘，并围绕其展示服装分层、不同表情、核心道具、材质特写、及私密随身物品。\n" + "视觉规范构图布局:\n" + "中心位:放置角色全身立绘或主要动态姿势。\n" + "区域分布:在中心人物四周空白处，结构化、分区排列拆解元素，例如左侧服装，右侧表情，确保视觉清晰有组织。\n" + "视觉引导:使用手绘箭头或引导线，连接周边拆解物品与中心人物对应部位或所属区域。拆解内容-核心迭代区域:.服装分层:\n" + "将角色服装拆分为单品展示。多层穿搭需展示脱下外套后的内层状态。新增:私密内着拆解:独立展示内层衣物，重点突出款式、细节和材质。.表情集:\n" + "绘制3-4个不同头部特写，清晰展示角色在不同情境下的表情变化。材质特写:\n" + "选取 1-2个关键部位进行放大特写，展现其真实质地。新增:物品质感特写:对小物件材质进行精细描绘。·关联物品:\n" + "随身包袋与内容物:绘制角色日常包袋，模拟“打开”状态。根据角色画像，描绘包内最可能携带的、符合其职业、爱好、性格和生活习惯的个人物品，体现真实气息。\n" + "·美妆与护理:展示常用美妆或个人护理用品。根据角色画像，描绘符合其年龄、肤质、风格定位的组合。\n" + ".私密生活物件:具象化角色隐藏面物品。根据角色画像，推断并描绘一到两件最能代表其私密生活、情感寄托或内心世界的专属物品。·风格与注释:\n" + "画风: 高质量 2D 插画或概念设计草图风格，线条干净，色彩和谐。\n" + "背景:米黄色、羊皮纸或浅灰色纹理背景，营造专业设计手稿氛围，保持简洁。\n" + "文字说明: 在每个拆解元素旁模拟手写中文注释，简要说明材质、设计特点、功能。\n" + "执行逻辑\n" + "当用户提供一张图片或描述时:\n" + "1.分析主体的核心特征、穿着风格及潜在性格。\n" + "2.提取可拆解的一级元素(外套、鞋子、大表情)\n" + "3.脑补并设计二级深度元素(内衣风格?包里会有什么?)\t小红书\t\n" + "4.生成一张包含所有这些元素的组合图，确保透视准确，光影统一，注释清晰\n" + "5.使用中文生成一张包含所有元素的组合图，确保透视准蒲，光影统一，注释清晰。";

    /**
     * 漂浮岛立体模型
     */
    public static final String FLOATING_ISLAND_3D_MODEL_PROMPT = "创建一个超高清、超逼真的数字海报，呈现一个漂浮的小型迷你岛屿，形状像${location}，静卧在天空的白云上。将标志性地标、自然景观（如森林、山脉或海滩）和${location}独有的文化元素融入其中。在地形上用大型白色3D字母雕刻“${location}”。添加艺术细节，如本土鸟类、电影感光影、生动的色彩、空中视角和阳光反射，以增强真实感。超高质量";

    /**
     * 圣诞装饰品3D人物 Christmas Ornament 3D Character
     */
    public static final String CHRISTMAS_ORNAMENT_3D_CHARACTER_PROMPT = "一个透明的圣诞球挂在红色丝带上。里面是一个微型场景，将参考中的人物重新想象成可爱的3D Q版角色。他在一个迷你的未来AI办公桌上工作，桌上有三块发光的全息屏幕显示神经网络和代码。添加微小的植物、迷你咖啡杯、柔和的桌面灯光、浮动的UI图标，以及底部的雪花闪光。温暖神奇的圣诞光辉，玻璃上的电影级反射，舒适高端的微缩场景美学。电影感灯光、浅景深、玻璃上的柔和反光、超高精细材质、高细节、节日圣诞氛围。奇幻、精致且温馨。";

     /**
      * Q版品牌商店 3D Chibi-Style Miniature Brand Store
      */
     public static final String Q_BRAND_STORE_3D_CHIBI_STYLE_MINIATURE_BRAND_STORE_PROMPT = "以3D Q版迷你风格设计的${brandName}概念店，其外观创意灵感来自品牌最具标志性的产品或包装（例如巨型${coreProduct}）。该店铺为两层楼，大型玻璃窗清晰展示温馨精致的内部装饰：以${brandMainColor}为主题的装潢、温暖的灯光，以及穿着与${brandName}风格相符服装的忙碌员工。可爱的微型人物在街道上漫步或坐着，周围有长椅、街灯和盆栽，营造出迷人的城市景象。以Cinema 4D渲染的迷你城市景观风格，带有盲盒玩具美学，细节丰富且真实，沐浴在柔和灯光中，营造出放松的下午氛围。";

    /**
     * 人物转手办 (banana或seedDream4.5)
     */
    public static final String CHARACTER_TO_FIGURINE_PROMPT = " create a 1/7 scale commercialized figurine of the characters in the picture, in a realistic style, in a real environment. The figurine is placed on a clean computer desk. The figurine has a round transparent acrylic base, with no text on the base. The content on the computer screen is the Zbrush modeling process of this figurine. Next to the computer screen is a BANDAI-style toy packaging box printed with the original artwork.,The packaging features two-dimensional flat illustrations.Maintain consistency with the image .There are also tools for making figurines on the desk, such as brushes, paints, and small knives.";

    /**
     * 电商宣传海报 （banana pro）
     */
    public static final String ECOMMERCE_PROMOTION_POSTER_PROMPT = "设计这个产品的宣传海报，高端大气有冲击力";

    /**
     * 商品详情图（banana pro）,内容留空，如果没填默认模型自行搜索判断
     */
    public static final String PRODUCT_DETAIL_IMAGE_PROMPT = "生成这个商品在淘宝售卖的商品详情图 内容：{content}";

    /**
     * 电商场景图（banana pro）
     */
    public static final String ECOMMERCE_SCENE_IMAGE_PROMPT = "生成这个产品的使用场景图，高端大气上档次";

    /**
     * 一键生表情包 （banana pro）
     */
    public static final String Q_STYLE_EMOJI_STICKER_PROMPT = "为我生成图中角色的绘制Q版的，LINE风格的半身像表情包，注意头饰要正确彩色手绘风格，使用4x6布局，涵盖各种各样的常用聊天语句，或是一些有关的娱乐meme其他需求:不要原图复制。所有标注为手写简体中文。";


    /**
     * 小红书风格封面 
     */
    public static final String REDBOOK_STYLE_COVER_PROMPT = "生成这个产品的小红书风格封面";
}
