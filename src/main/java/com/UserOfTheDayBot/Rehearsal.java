package com.UserOfTheDayBot;

import com.UserOfTheDayBot.enums.Games;
import org.telegram.telegrambots.bots.DefaultAbsSender;
import org.telegram.telegrambots.bots.DefaultBotOptions;

import java.util.Collections;

/** Прогон церемонии в личку, без БД и без влияния на работающего бота:
 *  java -cp /app/app.jar com.UserOfTheDayBot.Rehearsal <личный chat_id> <pidor|hero> <id победителя> <имя> <счёт> [next] */
public class Rehearsal {
    public static void main(String[] a) throws Exception {
        if (a[0].startsWith("-")) throw new IllegalArgumentException("Репетиция только в личку, не в группу");
        AppConfig config = AppConfig.fromEnv();
        DefaultAbsSender sender = new DefaultAbsSender(new DefaultBotOptions(), config.getBotToken()) { };
        Ceremony c = new Ceremony(sender, config.getCeremonyDir());
        c.say(a[0], "🎬 <b>РЕПЕТИЦИЯ</b>. Победитель выбран наугад, к настоящему счёту отношения не имеет.");
        c.show(new YearTitle(a[0], a[1].equals("hero") ? Games.user_of_the_day : Games.loser_of_the_day, 2026,
                Integer.parseInt(a[4]), Collections.singletonList(Long.parseLong(a[2])), Collections.singletonList(a[3])), a.length > 5);
        System.out.println("rehearsal done");
        System.exit(0);
    }
}
