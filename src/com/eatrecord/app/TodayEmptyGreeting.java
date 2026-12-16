package com.eatrecord.app;

import java.util.concurrent.ThreadLocalRandom;

final class TodayEmptyGreeting {
    static final String PREFERENCE = "today_empty_greeting";
    private static final TodayEmptyGreeting[] GREETINGS = {
            new TodayEmptyGreeting("点击右下角餐食按钮添加美食哦～"),
            new TodayEmptyGreeting("希望你今天能吃到合胃口的美味～"),
            new TodayEmptyGreeting("给今天留一口喜欢的味道～"),
            new TodayEmptyGreeting("今天也记得好好吃饭～"),
            new TodayEmptyGreeting("从暖乎乎的一口开始吧～"),
            new TodayEmptyGreeting("今天的小美好，从吃饭开始～"),
            new TodayEmptyGreeting("慢慢吃，享受眼前这一口～"),
            new TodayEmptyGreeting("点右下角的笔，记下喜欢的一餐～"),
            new TodayEmptyGreeting("平常的一餐，也可以吃得开心～"),
            new TodayEmptyGreeting("愿你今天吃得开心～ (^‿^)")
    };
    final String message;

    private TodayEmptyGreeting(String message) {
        this.message = message;
    }

    static int nextIndex(int previous) {
        if (previous < 0 || previous >= GREETINGS.length) {
            return ThreadLocalRandom.current().nextInt(GREETINGS.length);
        }
        int index = ThreadLocalRandom.current().nextInt(GREETINGS.length - 1);
        return index >= previous ? index + 1 : index;
    }

    static TodayEmptyGreeting at(int index) {
        return GREETINGS[index];
    }
}
