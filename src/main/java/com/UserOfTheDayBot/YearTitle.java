package com.UserOfTheDayBot;

import com.UserOfTheDayBot.enums.Games;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Снимок итога года по одной игре в одном чате (строка таблицы year_titles).
 *  Победителей может быть несколько — при равном счёте титул делят. */
public class YearTitle {
    final String chatId;
    final Games game;
    final int year;
    final int count;
    final List<Long> winnerIds;
    final List<String> winnerNames;

    YearTitle(String chatId, Games game, int year, int count, List<Long> winnerIds, List<String> winnerNames) {
        this.chatId = chatId;
        this.game = game;
        this.year = year;
        this.count = count;
        this.winnerIds = winnerIds;
        this.winnerNames = winnerNames;
    }

    static int counter(UserForBD u, Games game) {
        return game == Games.user_of_the_day ? u.getUserDayCounter() : u.getLoserDayCounter();
    }

    /** Итог по счётчикам; null — в этом году никто не играл. */
    static YearTitle of(String chatId, Games game, int year, List<UserForBD> players) {
        int max = 0;
        for (UserForBD u : players) max = Math.max(max, counter(u, game));
        if (max == 0) return null;
        List<Long> ids = new ArrayList<Long>();
        List<String> names = new ArrayList<String>();
        for (UserForBD u : players) {
            if (counter(u, game) == max) {
                ids.add(u.getID());
                names.add(u.getNotificationName());
            }
        }
        return new YearTitle(chatId, game, year, max, ids, names);
    }

    /** Какой год пора закрыть, судя по последнему розыгрышу, или -1.
     *  Розыгрыш 31 декабря закрывает год сразу. Более ранний — только когда год уже сменился,
     *  поэтому пропущенная (бот был выключен) полночь догоняется при старте. */
    static int yearToClose(long lastRunDay, LocalDate today) {
        if (lastRunDay <= 0) return -1;
        LocalDate last = LocalDate.ofEpochDay(lastRunDay);
        if (last.getYear() < today.getYear()) return last.getYear();
        boolean lastDayOfYear = last.getMonthValue() == 12 && last.getDayOfMonth() == 31;
        return lastDayOfYear && last.equals(today) ? last.getYear() : -1;
    }
}
