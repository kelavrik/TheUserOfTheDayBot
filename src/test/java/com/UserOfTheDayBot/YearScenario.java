package com.UserOfTheDayBot;

import com.UserOfTheDayBot.enums.Games;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.telegram.telegrambots.meta.api.methods.BotApiMethod;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.ApiResponse;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException;

import java.io.Serializable;
import java.sql.*;
import java.time.*;
import java.util.*;

/** Сценарии смены года на отдельной базе, с подставными часами и Telegram. Запускать только на пустой тестовой БД:
 *  DB_NAME обязан заканчиваться на _test. */
public class YearScenario {
    static final List<String> log = Collections.synchronizedList(new ArrayList<String>());
    static final String CHAT = "-777";
    static volatile int fail429 = 0;
    static int failed = 0;

    static class FakeBot extends Bot {
        FakeBot(AppConfig c) { super(c); }
        @Override @SuppressWarnings("unchecked")
        public <T extends Serializable, M extends BotApiMethod<T>> T execute(M m) throws TelegramApiException {
            if (fail429 > 0) {
                fail429--;
                try {
                    throw new TelegramApiRequestException("429", new ObjectMapper().readValue(
                            "{\"ok\":false,\"error_code\":429,\"description\":\"Too Many Requests\",\"parameters\":{\"retry_after\":0}}", ApiResponse.class));
                } catch (java.io.IOException e) { throw new RuntimeException(e); }
            }
            if (m instanceof SendMessage) {
                log.add(((SendMessage) m).getText());
                Message r = new Message(); r.setMessageId(log.size()); return (T) r;
            }
            return null;
        }
    }

    static Connection db() throws SQLException { AppConfig c = AppConfig.fromEnv(); return DriverManager.getConnection(c.getDbUrl() + "?useSSL=false&allowPublicKeyRetrieval=true", c.getDbUser(), c.getDbPassword()); }
    static void sql(String... q) throws SQLException { try (Connection c = db(); Statement s = c.createStatement()) { for (String x : q) s.executeUpdate(x); } }
    static String one(String q) throws SQLException { try (Connection c = db(); ResultSet r = c.createStatement().executeQuery(q)) { r.next(); return r.getString(1); } }
    static void clock(String local) { Bot.clockShiftSeconds = Duration.between(ZonedDateTime.now(ZoneId.of("Europe/Moscow")), LocalDateTime.parse(local).atZone(ZoneId.of("Europe/Moscow"))).getSeconds(); }
    static long day(String d) { return LocalDate.parse(d).toEpochDay(); }

    /** игроки 1..3: счётчики пидора l1..l3, красавчика u1..u3; последние розыгрыши — в заданные дни */
    static void seed(int[] l, int[] u, String lDay, String uDay) throws SQLException {
        log.clear();
        sql("DELETE FROM year_titles", "DELETE FROM chat_user", "DELETE FROM chats", "DELETE FROM users",
                "INSERT INTO chats (chat_id, loser_of_the_day_run_day, user_of_the_day_run_day) VALUES (-777," + day(lDay) + "," + day(uDay) + ")");
        for (int i = 0; i < 3; i++) sql("INSERT INTO users VALUES (" + (i + 1) + ",'nick_" + (i + 1) + "','P" + (i + 1) + "')",
                "INSERT INTO chat_user VALUES (-777," + (i + 1) + "," + u[i] + "," + l[i] + ")");
    }
    static String counters() throws SQLException { return one("SELECT CONCAT(SUM(loser_counter),'/',SUM(user_day_counter)) FROM chat_user"); }
    /** Сумма счётчиков в ответе на /stats или /pidorstats. */
    static int stats(FakeBot b, Games g) {
        b.sendStatisticOfTheGame(CHAT, g); int sum = 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("- (\\d+) раз").matcher(log.get(log.size() - 1));
        while (m.find()) sum += Integer.parseInt(m.group(1)); return sum;
    }
    static int at(String part) { synchronized (log) { for (int i = 0; i < log.size(); i++) if (log.get(i).contains(part)) return i; } return -1; }
    static boolean wait(String part, int sec) throws InterruptedException { for (int i = 0; i < sec * 10; i++) { if (at(part) >= 0) return true; Thread.sleep(100); } return false; }
    static void check(String what, boolean ok) { System.out.println((ok ? "  ok   " : "  FAIL ") + what); if (!ok) { failed++; synchronized (log) { for (String s : log) System.out.println("       | " + s.replace("\n", " ⏎ ")); } } }

    public static void main(String[] a) throws Exception {
        AppConfig cfg = AppConfig.fromEnv();
        if (!cfg.getDbUrl().endsWith("_test")) throw new IllegalStateException("только тестовая база");
        Ceremony.timeScale = 0.01;
        new DBHandler(cfg).closeConnection(); // создаёт схему
        sql("ALTER TABLE year_titles DROP COLUMN stats"); new DBHandler(cfg).closeConnection(); // как после v1.5.0: колонка должна вернуться
        int[] l = {30, 20, 5}, u = {4, 15, 2};

        System.out.println("1. 30 декабря: деплой и обычный розыгрыш ничего не закрывают");
        seed(l, u, "2026-12-29", "2026-12-27"); clock("2026-12-30T19:00:00");
        FakeBot b = new FakeBot(cfg); b.runGame(CHAT, Games.loser_of_the_day); Thread.sleep(1500);
        check("счётчики целы: " + counters(), counters().equals("56/21"));
        check("титулов нет", one("SELECT COUNT(*) FROM year_titles").equals("0"));

        System.out.println("2. 31 декабря: /pidor и сразу /run; первый ответ Telegram — 429");
        seed(l, u, "2026-12-30", "2026-12-27"); clock("2026-12-31T20:00:00");
        b = new FakeBot(cfg); fail429 = 0; b.runGame(CHAT, Games.loser_of_the_day);
        check("пидор закрыт, красавчик нет: " + counters(), counters().equals("0/21"));
        b.runGame(CHAT, Games.user_of_the_day); b.runGame(CHAT, Games.user_of_the_day);
        check("/run во время церемонии отложен один раз", at("Тихо, идёт церемония") >= 0 && counters().equals("0/21"));
        fail429 = 2;
        check("пидор года объявлен несмотря на 429", wait("ПИДОР 2026 ГОДА", 15));
        check("имя и счёт верные", at("P1 (@nick_1)</b>") >= 0);
        check("после церемонии сам прошёл /run и объявлен красавчик", wait("КРАСАВЧИК 2026 ГОДА", 40) && at("P2 (@nick_2)</b>") >= 0);
        check("финал ровно после обоих", wait("Розыгрыш 2026 закрыт", 10) && at("Розыгрыш 2026 закрыт") > at("КРАСАВЧИК 2026 ГОДА"));
        check("вечером 31-го статистика ещё за 2026", stats(b, Games.loser_of_the_day) == 56 && stats(b, Games.user_of_the_day) == 22);
        clock("2027-01-01T00:00:05"); check("после полуночи статистика с нуля", stats(b, Games.loser_of_the_day) == 0 && stats(b, Games.user_of_the_day) == 0);
        clock("2026-12-31T20:30:00");
        check("счётчики обнулены: " + counters(), counters().equals("0/0"));
        int before = log.size(); b.runGame(CHAT, Games.loser_of_the_day); Thread.sleep(500);
        check("повторный /pidor 31-го — только прежний ответ", log.size() == before + 1 && counters().equals("0/0"));

        System.out.println("3. 31-го крутили только /pidor: подсказка, полночь, утренний розыгрыш, полдень после рестарта");
        seed(l, u, "2026-12-30", "2026-12-27"); clock("2026-12-31T20:00:00");
        b = new FakeBot(cfg); b.runGame(CHAT, Games.loser_of_the_day);
        check("подсказка про /run", wait("Жмите /run сегодня", 15)); log.clear();
        clock("2026-12-31T23:59:57"); b = new FakeBot(cfg);
        check("поздравление в полночь обещает красавчика", wait("С НОВЫМ 2027 ГОДОМ", 15) && at("объявляю красавчика 2026") >= 0);
        check("красавчик закрыт, но не объявлен", counters().equals("0/0") && at("КРАСАВЧИК") < 0);
        b.runGame(CHAT, Games.user_of_the_day); Thread.sleep(300);
        check("утренний /run идёт в 2027-й: " + counters(), counters().equals("0/1")); log.clear();
        clock("2027-01-01T11:59:55"); b = new FakeBot(cfg);
        check("в полдень после рестарта объявлен P2", wait("КРАСАВЧИК 2026 ГОДА", 25) && at("P2 (@nick_2)</b>") >= 0 && at("ПИДОР 2026") < 0);
        check("счёт 2027 не сброшен: " + counters(), wait("Стартует розыгрыш 2027", 10) && counters().equals("0/1")); log.clear();
        clock("2027-01-01T18:00:00"); b = new FakeBot(cfg); Thread.sleep(1500);
        check("повторный рестарт ничего не повторяет", at("2026") < 0 && at("Стартует") < 0 && at("%") < 0);

        System.out.println("4. бот был выключен с 30 декабря по 1 января 15:00; ничья у пидоров");
        seed(new int[]{12, 12, 3}, u, "2026-12-30", "2026-12-27"); clock("2027-01-01T15:00:00");
        b = new FakeBot(cfg);
        check("титул делят двое", wait("ПИДОРЫ 2026 ГОДА", 15) && at("P1 (@nick_1) и P2 (@nick_2)") >= 0);
        check("между титулами связка, потом красавчик", wait("КРАСАВЧИК 2026 ГОДА", 15) && at("второй конверт") > at("ПИДОРЫ") && at("второй конверт") < at("КРАСАВЧИК 2026 ГОДА"));

        System.out.println("5. бот упал посреди церемонии 31-го");
        seed(new int[]{0, 0, 0}, u, "2026-12-31", "2026-12-27");
        sql("INSERT INTO year_titles (chat_id, game, year, win_count, winner_ids, winner_names, announced) VALUES (-777,'loser_of_the_day',2026,31,'1','P1',0)"); clock("2026-12-31T21:00:00");
        b = new FakeBot(cfg);
        check("после рестарта церемония доиграна", wait("ПИДОР 2026 ГОДА", 15) && at("31 раз за год") >= 0);
        check("отмечена как объявленная", wait("Жмите /run", 10) && one("SELECT SUM(announced) FROM year_titles").equals("1"));

        check("ролик для ничьей", Ceremony.videoName(new YearTitle(CHAT, Games.loser_of_the_day, 2026, 1, Arrays.asList(5L, 9L), Arrays.asList("a", "b"))).equals("pidor_5_9.mp4"));
        System.out.println("6. склонения"); check("1 раз, 2 раза, 5 раз, 11 раз, 42 раза, 112 раз", (Ceremony.times(1) + Ceremony.times(2) + Ceremony.times(5) + Ceremony.times(11) + Ceremony.times(42) + Ceremony.times(112)).equals("1 раз2 раза5 раз11 раз42 раза112 раз"));
        System.out.println(failed == 0 ? "ВСЕ СЦЕНАРИИ ПРОШЛИ" : "ПРОВАЛОВ: " + failed); System.exit(failed == 0 ? 0 : 1);
    }
}
