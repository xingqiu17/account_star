package com.asterfall.accountbook.domain.rule

object WeChatTextNormalizer {
    private val replacements = listOf(
        "轉賬帳單詳紀錄類別還貸銀錢餘額寶" to "转账账单详纪录类别还贷银钱余额宝",
        "發傳紅進說編輯認領對來戶稱給從" to "发传红进说编辑认领对来户称给从",
        "點時號碼訂問題見請憑證電與這筆" to "点时号码订问题见请凭证电与这笔",
        "開關閉敗凍結處無實際動態遲銷" to "开关闭败冻结处无实际动态迟销",
        "務設現訊親屬護費樂儲蓄間應該" to "务设现讯亲属护费乐储蓄间应该",
        "繳網螞蟻唄條學習車會員話機氣" to "缴网蚂蚁呗条学习车会员话机气",
        "張劉陳楊黃陸鄭門廣東區場購買賣飯館" to "张刘陈杨黄陆郑门广东区场购买卖饭馆",
        "狀準備沖達選篩驗頻內確償詢測試" to "状准备冲达选筛验频内确偿询测试",
        "記細歷經資產讓獎勵優險簽掃過許" to "记细历经资产让奖励优险签扫过许",
        "換語鍵盤鈕總結載騰財獲僅紋" to "换语键盘钮总结载腾财获仅纹",
        "搜尋為統計報" to "搜寻为统计报",
        "－−＋：" to "--+:"
    ).flatMap { (from, to) -> from.zip(to) }.toMap()

    private val chat = Regex(
        "聊天(?:消息|信息|详情|讯息)|按住\\s*(?:说话|转为文字)|切换(?:语音|键盘)|更多功能按钮|已被接收|已被领取|通话时长"
    )
    private val button = Regex("[,，]\\s*按钮(?:[。.,，].*)?$")

    fun control(text: String) = normalize(text.trim()).replace(button, "").trimEnd()

    fun chatControl(label: String) = chat.containsMatchIn(label)

    fun normalize(text: String): String = buildString(text.length) {
        for (char in text) append(replacements[char] ?: char)
    }
}
