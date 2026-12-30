package cn.rijian.daily;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.Locale;
import java.util.regex.*;

final class Payment {
    static final String[] PACKAGES = {"com.tencent.mm", "com.eg.android.AlipayGphone",
            "com.chinamworld.bocmbci", "com.android.bankabc"};
    static final String[] LABELS = {"微信", "支付宝", "中国银行", "农业银行"};
    String amountReason = "未提供金额";
    String kind, merchant = "", reference = "", category = "其他";
    long cents, time;
    static String hash(String input) {
        try {
            byte[] bytes =
                    MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder();
            for (byte b : bytes) out.append(String.format(Locale.ROOT, "%02x", b));
            return out.toString();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
    static boolean eligible(boolean enabled, int source, String channel, boolean conversation) {
        return enabled && source >= 0 && source < PACKAGES.length && !conversation && channel != null
                && channel.matches(
                        "(?i)(?:(?:wechat[._-]pay|weixin[._-]pay|wxpay|payment|pay_notice|transaction|bank_transaction)(?:[._-]v?[0-9]{1,3})?|支付通知|支付服务通知|动账通知|微信支付(?:通知|凭证)?|交易通知|账户变动通知|资金变动通知)");
    }
    enum Route { BODY, TITLE_ONLY, CHAT, GROUP, CHANNEL, TITLE }
    static boolean serviceLabel(String title) {
        return title.matches(
                "(?i)(?:微信支付(?:凭证|通知)?|WeChat Pay)(?:\\s*[-·：:]\\s*(?:支付凭证|付款凭证|支付成功|商户消费|充值通知))?");
    }
    static Route route(int source, String channel, String channelName, String title, boolean message,
            boolean summary, boolean wxService) {
        if (summary)
            return Route.GROUP;
        boolean fixed = eligible(true, source, channel, false);
        boolean dedicated = fixed || eligible(true, source, channelName, false);
        boolean service = source == 0 && serviceLabel(title);
        boolean known = service
                || title.matches(
                        "支付宝支付|支付成功|交易提醒|动账通知|退款通知|收款通知|消费提醒|账户变动通知|微信支付凭证|付款凭证|支付凭证|充值通知");
        // A display name alone can belong to a contact. Do not open that message.
        if (source == 0 && wxService)
            return known || title.equals("微信") || title.isEmpty() ? Route.BODY : Route.TITLE;
        if (message) {
            if (service && fixed)
                return Route.BODY;
            return service ? Route.TITLE_ONLY : Route.CHAT;
        }
        if (!dedicated)
            return service ? Route.TITLE_ONLY : Route.CHANNEL;
        if (known || source == 0 && title.equals("微信"))
            return Route.BODY;
        return Route.TITLE;
    }
    static Payment pending(long posted) {
        Payment p = new Payment();
        p.time = posted;
        p.kind = "待确认";
        return p;
    }
    String identifier(String owner, int src, String key, long posted) {
        String identity = reference.isEmpty() ? key + "|" + posted : reference;
        return "auto" + src + hash(owner + "|" + src + "|" + kind + "|" + cents + "|" + identity);
    }
    // Called only for candidates within the same owner's amount and time window.
    int compare(int src, int other, String otherMerchant, String otherRef, String otherKind) {
        if (!kind.equals(otherKind))
            return 0;
        if (src == other && !reference.isEmpty() && !otherRef.isEmpty() && !reference.equals(otherRef))
            return 0;
        if (src != other && !reference.isEmpty() && reference.equals(otherRef) && !merchant.isEmpty()
                && merchant.equals(otherMerchant))
            return 2;
        return 1;
    }
    static Payment parse(String title, String body, long posted) {
        if (title.matches("(?is).*(验证码|密码|verification code).*") || body.length() > 4096
                || body.matches(
                        "(?is).*(验证码|密码|动态码|校验码|口令|verification code|one.time|\\bOTP\\b|失败|已取消|已撤销|未支付|未付款|未成功|不成功|未完成|支付未成功|待支付|待付款|请付款|付款请求|请勿|余额不足).*"))
            return null;
        Payment p = pending(posted);
        String content = title + "\n" + body;
        if (content.matches("(?is).*(充值|top[ -]?up|recharge).*"))
            p.kind = "充值";
        else if (content.contains("退款"))
            p.kind = content.matches("(?s).*退款(成功|到账|入账).*") ? "退款" : "待确认退款";
        else if (content.contains("报销"))
            p.kind = "报销";
        else if (content.contains("转账"))
            p.kind = content.matches("(?s).*转账(?:已)?(?:成功|到账|完成).*") ? "转账" : "待确认转账";
        else if (content.matches("(?s).*(收款成功|收入到账).*"))
            p.kind = "收入";
        else if (
                content.matches(
                        "(?is).*(支付成功|付款成功|刷卡消费|消费支出|已向[^\\n]{1,45}(付款|支付)|已支付|payment successful|you paid).*"))
            p.kind = "支出";
        boolean foreign = content.matches("(?is).*(USD|HKD|JPY|EUR|港币|美元|日元|欧元|\\$).*");
        Matcher m =
                Pattern.compile(
                               "(?i)(?:[¥￥]|人民币|\\bCNY\\b|\\bRMB\\b)\\s*(\\d{1,8}(?:\\.\\d{1,2})?)(?![\\d.,])|(?<![\\d.,])(\\d{1,8}(?:\\.\\d{1,2})?)\\s*(?:元|CNY\\b)")
                        .matcher(body);
        if (foreign)
            p.amountReason = "币种待核对";
        else if (m.find()) {
            p.cents = new BigDecimal(m.group(1) != null ? m.group(1) : m.group(2))
                              .movePointRight(2)
                              .longValueExact();
            if (m.find()) {
                p.cents = 0;
                p.amountReason = "存在多个金额";
            } else if (p.cents == 0)
                p.amountReason = "金额为零";
        }
        if ("支出".equals(p.kind)
                && body.matches(
                        "(?is).*(收款|转入|退回|授权|预扣|预估|优惠券|预计|待确认|申请中|手续费|余额|balance).*"))
            p.kind = "待确认";
        if (p.cents == 0 && p.amountReason.equals("未提供金额") && body.matches("(?is).*[¥￥元0-9].*"))
            p.amountReason = "金额格式无法识别";
        m = Pattern.compile(
                           "(?:商户(?:名称)?|商家(?:名称)?|收款商户)[：:]\\s*([\\p{IsHan}A-Za-z·]+(?: [A-Za-z]+){0,3})(?=$|[\\r\\n，,；;。]|\\s+(?:交易|订单|支付|金额))")
                    .matcher(body);
        if (m.find() && m.group(1).length() <= 30)
            p.merchant = m.group(1);
        m = Pattern.compile("(?:交易号|交易编号|订单号)[：:]\\s*([A-Za-z0-9-]{6,64})(?![A-Za-z0-9-])")
                    .matcher(body);
        if (m.find())
            p.reference = hash(m.group(1));
        m = Pattern.compile("交易时间[：:]\\s*(\\d{4}-\\d\\d-\\d\\d[ T]\\d\\d:\\d\\d(?::\\d\\d)?)")
                    .matcher(body);
        if (m.find())
            try {
                p.time = LocalDateTime.parse(m.group(1).replace(' ', 'T'))
                                 .atZone(ZoneId.systemDefault())
                                 .toInstant()
                                 .toEpochMilli();
            } catch (RuntimeException ignored) {
                p.kind = "待确认";
            }
        if (p.kind.equals("支出")) {
            if (p.merchant.matches(".*(餐厅|餐饮|食堂|饭店).*"))
                p.category = "餐饮";
            if (p.merchant.matches(".*(公交|地铁).*"))
                p.category = "交通";
        }
        return p;
    }
}
