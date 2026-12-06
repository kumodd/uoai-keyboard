package com.frogobox.appkeyboard.input

import android.view.inputmethod.InputConnection

/**
 * Offline Simplified Chinese Pinyin composition engine with phrase & single-syllable Hanzi candidates.
 */
class PinyinEngine {

    private val phraseMap = mapOf(
        "nihao" to listOf("你好", "拟好"),
        "zheshi" to listOf("这是", "这事"),
        "anzhuo" to listOf("安卓"),
        "jianpan" to listOf("键盘"),
        "shurufa" to listOf("输入法"),
        "ceshi" to listOf("测试", "侧室"),
        "zhongguo" to listOf("中国"),
        "zhongwen" to listOf("中文"),
        "women" to listOf("我们"),
        "nimen" to listOf("你们"),
        "tamen" to listOf("他们", "她们", "它们"),
        "xiexie" to listOf("谢谢"),
        "zaijian" to listOf("再见"),
        "qingwen" to listOf("请问"),
        "keyi" to listOf("可以"),
        "meiyou" to listOf("没有"),
        "xihuan" to listOf("喜欢"),
        "zhidao" to listOf("知道"),
        "shenme" to listOf("什么"),
        "zenme" to listOf("怎么"),
        "weishenme" to listOf("为什么"),
        "yinwei" to listOf("因为"),
        "suoyi" to listOf("所以"),
        "danshi" to listOf("但是"),
        "ruguo" to listOf("如果"),
        "shijian" to listOf("时间"),
        "difang" to listOf("地方"),
        "pengyou" to listOf("朋友"),
        "gongzuo" to listOf("工作"),
        "xuexi" to listOf("学习"),
        "shouji" to listOf("手机"),
        "diannao" to listOf("电脑"),
        "wangluo" to listOf("网络"),
        "xinxi" to listOf("信息"),
        "fasong" to listOf("发送"),
        "sousuo" to listOf("搜索"),
        "shezhi" to listOf("设置"),
        "yuyan" to listOf("语言"),
        "wenti" to listOf("问题"),
        "daan" to listOf("答案"),
        "kaishi" to listOf("开始"),
        "jieshu" to listOf("结束"),
        "wancheng" to listOf("完成"),
        "queding" to listOf("确定"),
        "quxiao" to listOf("取消"),
        "baocun" to listOf("保存"),
        "shanchu" to listOf("删除"),
        "fuzhi" to listOf("复制"),
        "zhantie" to listOf("粘贴")
    )

    private val syllableMap = mapOf(
        "a" to listOf("啊", "阿", "爱"),
        "ai" to listOf("爱", "哎", "矮"),
        "an" to listOf("安", "按", "暗"),
        "ang" to listOf("昂"),
        "ao" to listOf("奥", "傲", "熬"),
        "ba" to listOf("吧", "把", "八", "爸"),
        "bai" to listOf("白", "百", "拜"),
        "ban" to listOf("版", "半", "办"),
        "bang" to listOf("帮", "棒", "榜"),
        "bao" to listOf("包", "报", "保", "宝"),
        "bei" to listOf("北", "被", "备", "杯"),
        "ben" to listOf("本", "奔"),
        "bi" to listOf("比", "笔", "必", "闭"),
        "bian" to listOf("边", "变", "编"),
        "biao" to listOf("表", "标"),
        "bie" to listOf("别"),
        "bin" to listOf("宾"),
        "bing" to listOf("并", "冰", "病"),
        "bo" to listOf("波", "播", "伯"),
        "bu" to listOf("不", "部", "步", "布"),
        "ca" to listOf("擦"),
        "cai" to listOf("才", "菜", "猜"),
        "can" to listOf("参", "餐"),
        "cang" to listOf("仓", "藏"),
        "cao" to listOf("草", "操"),
        "ce" to listOf("测", "策", "册"),
        "ceng" to listOf("曾", "层"),
        "cha" to listOf("查", "茶", "差"),
        "chai" to listOf("拆"),
        "chan" to listOf("产"),
        "chang" to listOf("长", "常", "场"),
        "chao" to listOf("超", "朝", "炒"),
        "che" to listOf("车", "撤"),
        "chen" to listOf("陈", "沉"),
        "cheng" to listOf("成", "城", "程"),
        "chi" to listOf("吃", "持", "迟"),
        "chong" to listOf("充", "重", "虫"),
        "chou" to listOf("抽", "臭"),
        "chu" to listOf("出", "初", "处"),
        "chuan" to listOf("传", "穿", "船"),
        "chuang" to listOf("创", "窗", "床"),
        "chui" to listOf("吹"),
        "chun" to listOf("春"),
        "ci" to listOf("次", "词", "此"),
        "cong" to listOf("从", "聪"),
        "cu" to listOf("粗", "促"),
        "cun" to listOf("存", "村"),
        "cuo" to listOf("错"),
        "da" to listOf("大", "打", "达", "答"),
        "dai" to listOf("带", "代", "待"),
        "dan" to listOf("但", "单", "蛋"),
        "dang" to listOf("当", "党", "档"),
        "dao" to listOf("到", "道", "导", "刀"),
        "de" to listOf("的", "得", "德"),
        "deng" to listOf("等", "灯", "登"),
        "di" to listOf("地", "第", "低", "底"),
        "dian" to listOf("点", "电", "店"),
        "diao" to listOf("调", "掉"),
        "die" to listOf("跌", "爹"),
        "ding" to listOf("定", "订", "顶"),
        "dong" to listOf("东", "动", "懂"),
        "dou" to listOf("都", "豆", "斗"),
        "du" to listOf("读", "度", "都", "独"),
        "duan" to listOf("段", "短", "断"),
        "dui" to listOf("对", "队"),
        "dun" to listOf("顿", "盾"),
        "duo" to listOf("多", "朵", "躲"),
        "e" to listOf("饿", "额", "恶"),
        "en" to listOf("嗯", "恩"),
        "er" to listOf("而", "二", "儿", "耳"),
        "fa" to listOf("法", "发", "罚"),
        "fan" to listOf("反", "饭", "翻"),
        "fang" to listOf("方", "放", "房", "防"),
        "fei" to listOf("飞", "非", "费"),
        "fen" to listOf("分", "份", "粉"),
        "feng" to listOf("风", "封", "丰"),
        "fu" to listOf("服", "复", "福", "父"),
        "gai" to listOf("改", "该", "盖"),
        "gan" to listOf("感", "干", "敢"),
        "gang" to listOf("刚", "港", "钢"),
        "gao" to listOf("高", "告", "搞"),
        "ge" to listOf("个", "各", "哥", "歌"),
        "gei" to listOf("给"),
        "gen" to listOf("跟", "根"),
        "geng" to listOf("更", "耕"),
        "gong" to listOf("工", "公", "共", "功"),
        "gou" to listOf("够", "购", "狗"),
        "gu" to listOf("古", "故", "固"),
        "gua" to listOf("挂", "瓜"),
        "guai" to listOf("怪"),
        "guan" to listOf("关", "管", "观"),
        "guang" to listOf("光", "广"),
        "gui" to listOf("贵", "规", "归"),
        "guo" to listOf("国", "过", "果"),
        "ha" to listOf("哈"),
        "hai" to listOf("还", "海", "害"),
        "han" to listOf("汉", "喊", "寒"),
        "hang" to listOf("行", "航"),
        "hao" to listOf("好", "号", "毫"),
        "he" to listOf("和", "喝", "合", "河"),
        "hei" to listOf("黑"),
        "hen" to listOf("很", "恨"),
        "heng" to listOf("横"),
        "hong" to listOf("红", "宏"),
        "hou" to listOf("后", "候", "厚"),
        "hu" to listOf("胡", "护", "湖", "虎"),
        "hua" to listOf("话", "花", "画", "化"),
        "huai" to listOf("坏", "怀"),
        "huan" to listOf("欢", "换", "还"),
        "huang" to listOf("黄", "皇", "慌"),
        "hui" to listOf("会", "回", "汇"),
        "hun" to listOf("婚", "混"),
        "huo" to listOf("或", "火", "活", "货"),
        "ji" to listOf("机", "几", "记", "极", "级"),
        "jia" to listOf("家", "加", "价", "假"),
        "jian" to listOf("键", "见", "间", "件", "简"),
        "jiang" to listOf("将", "讲", "江"),
        "jiao" to listOf("叫", "教", "交", "角"),
        "jie" to listOf("接", "节", "解", "界"),
        "jin" to listOf("进", "今", "近", "金"),
        "jing" to listOf("经", "京", "精", "静"),
        "jiu" to listOf("就", "九", "久", "酒"),
        "ju" to listOf("句", "局", "具", "居"),
        "juan" to listOf("卷"),
        "jue" to listOf("觉", "决", "绝"),
        "jun" to listOf("军", "均"),
        "ka" to listOf("卡"),
        "kai" to listOf("开", "凯"),
        "kan" to listOf("看", "刊"),
        "kang" to listOf("康", "抗"),
        "kao" to listOf("考", "靠"),
        "ke" to listOf("可", "客", "课", "科"),
        "ken" to listOf("肯"),
        "kong" to listOf("空", "控"),
        "kou" to listOf("口", "扣"),
        "ku" to listOf("苦", "库", "哭"),
        "kua" to listOf("夸", "跨"),
        "kuai" to listOf("快", "块"),
        "kuan" to listOf("宽", "款"),
        "kuang" to listOf("况", "框"),
        "kui" to listOf("亏"),
        "kun" to listOf("困"),
        "kuo" to listOf("扩"),
        "la" to listOf("拉", "啦"),
        "lai" to listOf("来", "赖"),
        "lan" to listOf("蓝", "兰", "懒"),
        "lang" to listOf("浪", "狼"),
        "lao" to listOf("老", "劳"),
        "le" to listOf("了", "乐"),
        "lei" to listOf("类", "累", "雷"),
        "leng" to listOf("冷"),
        "li" to listOf("里", "理", "力", "立"),
        "lian" to listOf("连", "联", "脸"),
        "liang" to listOf("两", "亮", "量"),
        "liao" to listOf("聊", "料", "了"),
        "lie" to listOf("列", "裂"),
        "lin" to listOf("林", "临"),
        "ling" to listOf("零", "灵", "领"),
        "liu" to listOf("六", "流", "留"),
        "long" to listOf("龙"),
        "lou" to listOf("楼", "漏"),
        "lu" to listOf("路", "录", "绿"),
        "luan" to listOf("乱"),
        "lun" to listOf("论", "轮"),
        "luo" to listOf("落", "罗"),
        "ma" to listOf("吗", "妈", "马", "码"),
        "mai" to listOf("买", "卖", "麦"),
        "man" to listOf("满", "慢"),
        "mang" to listOf("忙", "盲"),
        "mao" to listOf("猫", "毛", "帽"),
        "me" to listOf("么"),
        "mei" to listOf("没", "每", "美"),
        "men" to listOf("们", "门"),
        "meng" to listOf("梦", "猛"),
        "mi" to listOf("米", "密", "秘"),
        "mian" to listOf("面", "免", "棉"),
        "miao" to listOf("秒", "妙", "描"),
        "mie" to listOf("灭"),
        "min" to listOf("民", "敏"),
        "ming" to listOf("明", "名", "命"),
        "mo" to listOf("模", "末", "磨"),
        "mou" to listOf("某"),
        "mu" to listOf("目", "木", "母"),
        "na" to listOf("那", "拿", "哪"),
        "nai" to listOf("奶", "耐"),
        "nan" to listOf("难", "南", "男"),
        "nao" to listOf("脑", "闹"),
        "ne" to listOf("呢"),
        "nei" to listOf("内"),
        "nen" to listOf("嫩"),
        "neng" to listOf("能"),
        "ni" to listOf("你", "尼", "拟"),
        "nian" to listOf("年", "念"),
        "niang" to listOf("娘"),
        "niao" to listOf("鸟"),
        "nie" to listOf("捏"),
        "nin" to listOf("您"),
        "ning" to listOf("宁"),
        "niu" to listOf("牛", "纽"),
        "nong" to listOf("农", "弄"),
        "nu" to listOf("努", "怒"),
        "nuan" to listOf("暖"),
        "nuo" to listOf("诺"),
        "ou" to listOf("欧", "偶"),
        "pa" to listOf("怕", "爬"),
        "pai" to listOf("拍", "排", "牌"),
        "pan" to listOf("盘", "判", "盼"),
        "pang" to listOf("旁", "胖"),
        "pao" to listOf("跑", "泡"),
        "pei" to listOf("配", "陪"),
        "pen" to listOf("盆"),
        "peng" to listOf("朋", "碰"),
        "pi" to listOf("批", "皮", "匹"),
        "pian" to listOf("片", "篇", "骗"),
        "piao" to listOf("票", "飘"),
        "pin" to listOf("品", "拼", "频"),
        "ping" to listOf("平", "评", "屏"),
        "po" to listOf("破", "迫"),
        "pu" to listOf("普", "铺"),
        "qi" to listOf("起", "期", "七", "气"),
        "qia" to listOf("卡", "恰"),
        "qian" to listOf("前", "千", "钱", "签"),
        "qiang" to listOf("强", "墙", "抢"),
        "qiao" to listOf("桥", "巧", "敲"),
        "qie" to listOf("切", "且"),
        "qin" to listOf("亲", "琴"),
        "qing" to listOf("请", "清", "轻", "情"),
        "qiong" to listOf("穷"),
        "qiu" to listOf("球", "求", "秋"),
        "qu" to listOf("去", "取", "区", "趣"),
        "quan" to listOf("全", "权", "圈"),
        "que" to listOf("确", "缺", "却"),
        "qun" to listOf("群"),
        "ran" to listOf("然", "燃"),
        "rang" to listOf("让"),
        "rao" to listOf("绕"),
        "re" to listOf("热"),
        "ren" to listOf("人", "认", "任"),
        "reng" to listOf("仍", "扔"),
        "ri" to listOf("日"),
        "rong" to listOf("容", "融"),
        "rou" to listOf("肉", "柔"),
        "ru" to listOf("入", "如", "乳"),
        "ruan" to listOf("软"),
        "rui" to listOf("瑞"),
        "run" to listOf("润"),
        "ruo" to listOf("若", "弱"),
        "sa" to listOf("洒", "撒"),
        "sai" to listOf("赛"),
        "san" to listOf("三", "散"),
        "sang" to listOf("桑"),
        "sao" to listOf("扫"),
        "se" to listOf("色"),
        "sen" to listOf("森"),
        "sha" to listOf("杀", "沙"),
        "shai" to listOf("晒"),
        "shan" to listOf("山", "删", "善"),
        "shang" to listOf("上", "商", "伤"),
        "shao" to listOf("少", "烧"),
        "she" to listOf("设", "社", "舍"),
        "shen" to listOf("什", "深", "身", "神"),
        "sheng" to listOf("生", "声", "省", "升"),
        "shi" to listOf("是", "试", "时", "事", "十", "实"),
        "shou" to listOf("手", "收", "受", "首"),
        "shu" to listOf("输", "书", "数", "树", "熟"),
        "shua" to listOf("刷"),
        "shuai" to listOf("帅", "摔"),
        "shuan" to listOf("栓"),
        "shuang" to listOf("双", "爽"),
        "shui" to listOf("水", "谁", "睡"),
        "shun" to listOf("顺"),
        "shuo" to listOf("说"),
        "si" to listOf("四", "思", "私", "死"),
        "song" to listOf("送", "松"),
        "sou" to listOf("搜"),
        "su" to listOf("速", "苏", "素"),
        "suan" to listOf("算", "酸"),
        "sui" to listOf("岁", "随", "碎"),
        "sun" to listOf("损", "孙"),
        "suo" to listOf("所", "锁", "缩"),
        "ta" to listOf("他", "她", "它", "塔"),
        "tai" to listOf("太", "台", "态"),
        "tan" to listOf("谈", "探", "叹"),
        "tang" to listOf("糖", "汤", "躺"),
        "tao" to listOf("套", "讨", "逃"),
        "te" to listOf("特"),
        "teng" to listOf("疼"),
        "ti" to listOf("提", "题", "体", "替"),
        "tian" to listOf("天", "田", "甜"),
        "tiao" to listOf("条", "跳", "调"),
        "tie" to listOf("贴", "铁"),
        "ting" to listOf("听", "停", "厅"),
        "tong" to listOf("同", "通", "统", "痛"),
        "tou" to listOf("头", "投", "透"),
        "tu" to listOf("图", "土", "突", "途"),
        "tuan" to listOf("团"),
        "tui" to listOf("推", "退"),
        "tun" to listOf("吞"),
        "tuo" to listOf("脱", "拖", "托"),
        "wa" to listOf("哇", "挖", "瓦"),
        "wai" to listOf("外"),
        "wan" to listOf("完", "万", "晚", "玩"),
        "wang" to listOf("网", "王", "忘", "望"),
        "wei" to listOf("为", "位", "微", "未", "卫"),
        "wen" to listOf("文", "问", "温", "稳"),
        "wo" to listOf("我", "握"),
        "wu" to listOf("无", "五", "物", "务", "误"),
        "xi" to listOf("西", "喜", "系", "洗", "息"),
        "xia" to listOf("下", "夏", "吓"),
        "xian" to listOf("先", "现", "线", "显"),
        "xiang" to listOf("想", "向", "像", "响", "项"),
        "xiao" to listOf("小", "笑", "校", "效"),
        "xie" to listOf("写", "谢", "些", "鞋"),
        "xin" to listOf("新", "心", "信", "欣"),
        "xing" to listOf("行", "星", "兴", "性"),
        "xiong" to listOf("兄", "胸"),
        "xiu" to listOf("修", "休", "秀"),
        "xu" to listOf("需", "许", "续", "序"),
        "xuan" to listOf("选", "宣"),
        "xue" to listOf("学", "雪", "血"),
        "xun" to listOf("寻", "讯", "训"),
        "ya" to listOf("呀", "压", "亚", "牙"),
        "yan" to listOf("眼", "言", "研", "严", "演"),
        "yang" to listOf("样", "阳", "养", "洋"),
        "yao" to listOf("要", "药", "摇", "咬"),
        "ye" to listOf("也", "夜", "页", "业"),
        "yi" to listOf("一", "以", "已", "意", "医", "易"),
        "yin" to listOf("因", "音", "引", "银"),
        "ying" to listOf("应", "影", "英", "硬"),
        "yong" to listOf("用", "永", "拥"),
        "you" to listOf("有", "又", "友", "右", "由"),
        "yu" to listOf("与", "于", "语", "雨", "鱼", "遇"),
        "yuan" to listOf("元", "原", "远", "圆", "愿"),
        "yue" to listOf("月", "越", "约", "乐"),
        "yun" to listOf("云", "运", "允"),
        "za" to listOf("杂"),
        "zai" to listOf("在", "再", "载"),
        "zan" to listOf("暂", "赞", "咱"),
        "zang" to listOf("脏", "藏"),
        "zao" to listOf("早", "造", "遭"),
        "ze" to listOf("则", "责"),
        "zen" to listOf("怎"),
        "zeng" to listOf("增", "曾"),
        "zha" to listOf("扎", "炸"),
        "zhai" to listOf("摘", "窄"),
        "zhan" to listOf("站", "占", "展", "战"),
        "zhang" to listOf("张", "长", "章", "涨"),
        "zhao" to listOf("找", "照", "招", "着"),
        "zhe" to listOf("这", "着", "者"),
        "zhen" to listOf("真", "阵", "镇"),
        "zheng" to listOf("正", "整", "证", "政"),
        "zhi" to listOf("知", "只", "直", "制", "指", "值"),
        "zhong" to listOf("中", "重", "种", "终"),
        "zhou" to listOf("周", "州", "洲"),
        "zhu" to listOf("主", "住", "注", "助", "祝"),
        "zhua" to listOf("抓"),
        "zhuan" to listOf("专", "转"),
        "zhuang" to listOf("装", "状"),
        "zhui" to listOf("追"),
        "zhun" to listOf("准"),
        "zhuo" to listOf("卓", "桌", "捉"),
        "zi" to listOf("字", "自", "子", "资"),
        "zong" to listOf("总", "宗"),
        "zou" to listOf("走"),
        "zu" to listOf("组", "足", "租", "族"),
        "zuan" to listOf("钻"),
        "zui" to listOf("最", "嘴", "醉"),
        "zun" to listOf("尊"),
        "zuo" to listOf("做", "作", "坐", "左")
    )

    private val buffer = StringBuilder()

    fun isComposing(): Boolean = buffer.isNotEmpty()

    fun getBuffer(): String = buffer.toString()

    fun processChar(ch: Char, ic: InputConnection?): Boolean {
        val lower = ch.lowercaseChar()
        if (lower !in 'a'..'z') {
            commitTopCandidate(ic)
            return false
        }
        buffer.append(lower)
        ic?.setComposingText(buffer.toString(), 1)
        return true
    }

    fun handleBackspace(ic: InputConnection?): Boolean {
        if (buffer.isEmpty()) return false
        buffer.deleteCharAt(buffer.length - 1)
        if (buffer.isNotEmpty()) {
            ic?.setComposingText(buffer.toString(), 1)
        } else {
            ic?.setComposingText("", 1)
        }
        return true
    }

    fun getCandidates(): List<String> {
        val query = buffer.toString()
        if (query.isEmpty()) return emptyList()

        val candidates = LinkedHashSet<String>()
        phraseMap[query]?.forEach { candidates.add(it) }
        syllableMap[query]?.forEach { candidates.add(it) }

        // Forward greedy syllable segmentation if multi-syllable
        val segmented = segmentSyllables(query)
        if (segmented.size > 1) {
            val combinedTop = segmented.joinToString("") { syl ->
                syllableMap[syl]?.firstOrNull() ?: syl
            }
            if (combinedTop != query) {
                candidates.add(combinedTop)
            }
        }

        // Prefix matches for partial Pinyin
        if (candidates.size < 4) {
            phraseMap.entries
                .firstOrNull { it.key.startsWith(query) }
                ?.value
                ?.forEach { candidates.add(it) }

            syllableMap.entries
                .filter { it.key.startsWith(query) }
                .take(4)
                .forEach { entry ->
                    entry.value.firstOrNull()?.let { candidates.add(it) }
                }
        }

        if (candidates.isEmpty()) {
            candidates.add(query)
        }
        return candidates.toList()
    }

    fun commitCandidate(candidate: String, ic: InputConnection?) {
        buffer.clear()
        ic?.commitText(candidate, 1)
    }

    fun commitTopCandidate(ic: InputConnection?) {
        if (buffer.isEmpty()) return
        val top = getCandidates().firstOrNull() ?: buffer.toString()
        buffer.clear()
        ic?.commitText(top, 1)
    }

    fun reset() {
        buffer.clear()
    }

    private fun segmentSyllables(input: String): List<String> {
        val result = mutableListOf<String>()
        var idx = 0
        while (idx < input.length) {
            var matched: String? = null
            val maxEnd = minOf(input.length, idx + 6)
            for (end in maxEnd downTo idx + 1) {
                val sub = input.substring(idx, end)
                if (syllableMap.containsKey(sub)) {
                    matched = sub
                    break
                }
            }
            if (matched != null) {
                result.add(matched)
                idx += matched.length
            } else {
                result.add(input.substring(idx, idx + 1))
                idx++
            }
        }
        return result
    }
}
