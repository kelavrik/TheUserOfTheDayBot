package com.UserOfTheDayBot;

import com.UserOfTheDayBot.enums.Games;
import org.telegram.telegrambots.meta.api.methods.pinnedmessages.PinChatMessage;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.send.SendVideo;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.bots.AbsSender;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException;

import java.io.File;
import java.util.concurrent.Callable;

/** Показ церемонии одного титула: разогрев → «живое» сообщение → ролик → поздравление победителя.
 *  Синхронный, длится чуть больше двух минут. Ничего не знает о БД и расписании.
 *  Telegram пускает в группу ~20 сообщений в минуту, поэтому прогресс — правки одного сообщения. */
class Ceremony {
    private static final long VIDEO_WATCH_MS = 48_000;

    /** Множитель пауз. Меняет только сценарный тест. */
    static volatile double timeScale = 1;

    static long scaled(long ms) {
        return (long) (ms * timeScale);
    }

    static void pause(long ms) throws InterruptedException {
        Thread.sleep(scaled(ms));
    }

    private final AbsSender sender;
    private final File videoDir;

    Ceremony(AbsSender sender, String videoDir) {
        this.sender = sender;
        this.videoDir = new File(videoDir);
    }

    private static final String[] PIDOR_TODAY = {
            "🚨🚨🚨 СТОП. Никто никуда не расходится",
            "Это был последний розыгрыш пидора в %d году. Счётчик остановлен 🛑",
            "Целый год слежки, и вот дело закрыто. Имя лежит в конверте ✉️"
    };
    private static final String[] PIDOR_NEXT_DAY = {
            "🚨🚨🚨 Подъём! 12:00, первое января",
            "Вчера кое-кто надеялся, что про пидора %d года забудут 😏",
            "Не забыли. Имя лежит в конверте ✉️"
    };
    private static final String[] PIDOR_PROGRESS = {
            "Снимаем отпечатки с барабана 🔎", "Допрашиваем соседей по чату 🚪", "Поднимаем записи с камер 📹",
            "Интерпол просит не вешать трубку ☎️", "Спутник навёлся на цель 🛰", "Группа захвата на месте 🚓"
    };
    private static final String[] HERO_TODAY = {
            "🎺🎺🎺 Дамы и господа, прошу встать",
            "Это был последний розыгрыш красавчика в %d году. Барабан замер 🥁",
            "Корону уже начистили. Осталось понять, на чью голову 👑"
    };
    private static final String[] HERO_NEXT_DAY = {
            "🎺🎺🎺 С Новым годом! Поправьте причёски",
            "Красавчик %d года ещё не знает, что он красавчик года 🤫",
            "Корону уже начистили. Осталось понять, на чью голову 👑"
    };
    private static final String[] HERO_PROGRESS = {
            "Стелем красную дорожку 🟥", "Полируем корону 👑", "Настраиваем фанфары 🎺",
            "Жюри спорит, почти до драки 🥊", "Конверт в зале ✉️", "Гасим свет 🌑"
    };

    /** Возвращает, когда поздравление отправлено. */
    void show(YearTitle t, boolean nextDay) throws InterruptedException {
        boolean pidor = t.game == Games.loser_of_the_day;
        String[] lead = pidor ? (nextDay ? PIDOR_NEXT_DAY : PIDOR_TODAY) : (nextDay ? HERO_NEXT_DAY : HERO_TODAY);
        for (int i = 0; i < lead.length; i++) {
            say(t.chatId, "<b>" + String.format(lead[i], t.year) + "</b>");
            pause(3500 + i * 700);
        }
        progress(t.chatId, pidor ? "📂 <b>Вскрываем дело</b>" : "✨ <b>Готовим сцену</b>", pidor ? PIDOR_PROGRESS : HERO_PROGRESS);

        if (sendVideo(t, pidor)) {
            pause(VIDEO_WATCH_MS);
        } else {
            countdown(t.chatId);
        }

        Message m = say(t.chatId, congratulation(t));
        if (m != null) {
            pause(1500);
            say(t.chatId, "🎉"); // одиночный эмодзи Telegram показывает крупно и с анимацией
            pin(t.chatId, m.getMessageId());
        }
    }

    static String congratulation(YearTitle t) {
        boolean pidor = t.game == Games.loser_of_the_day, tie = t.winnerNames.size() > 1;
        String names = escape(String.join(" и ", t.winnerNames)), n = times(t.count);
        String line = pidor ? "🌈👑🌈👑🌈👑🌈👑🌈" : "🏆✨👑✨🏆✨👑✨🏆";
        String title = (pidor ? (tie ? "ПИДОРЫ " : "ПИДОР ") : (tie ? "КРАСАВЧИКИ " : "КРАСАВЧИК ")) + t.year + " ГОДА";
        String body;
        if (tie) {
            body = "Счёт равный: по " + n + " за год. Корону придётся пилить 👑🪚\n\n"
                    + (pidor ? "Приговор общий, окончательный и обжалованию не подлежит до 31 декабря " + (t.year + 1) + " года 🥂"
                             : "Зато в " + (t.year + 1) + "-м будет что выяснять. Поздравляем обоих! 🥂");
        } else if (pidor) {
            body = "Барабан указал на это имя " + n + " за год. Случайность? Следствие так не считает 🕵️\n\n"
                    + "Год был длинный, конкуренция жёсткая, но корона не сползла. Носи с гордостью: приговор окончательный "
                    + "и обжалованию не подлежит до 31 декабря " + (t.year + 1) + " года 🥂";
        } else {
            body = n.substring(0, 1).toUpperCase() + n.substring(1) + " за год барабан смотрел на весь чат и выбирал именно это лицо. У барабана есть вкус 😎\n\n"
                    + "Пусть в " + (t.year + 1) + "-м деньги находят тебя сами, пробки расступаются, а зеркало первым говорит «доброе утро» 🥂";
        }
        return line + "\n\n<b>" + title + "\n" + names + "</b>\n\n" + line + "\n\n" + body;
    }

    static String times(int n) {
        int d = n % 10, h = n % 100;
        return n + (d >= 2 && d <= 4 && (h < 12 || h > 14) ? " раза" : " раз");
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** Полоса доползает до 99% и застревает — ради паузы. */
    private void progress(String chatId, String header, String[] stages) throws InterruptedException {
        Message m = say(chatId, header + "\n" + bar(0) + " 0%");
        pause(2200);
        if (m == null) return;
        for (int i = 0; i < stages.length; i++) {
            int pct = i == stages.length - 1 ? 99 : (i + 1) * 100 / stages.length;
            edit(chatId, m.getMessageId(), header + "\n" + bar(pct) + " " + pct + "%\n\n" + stages[i]);
            pause(2400);
        }
        pause(3500);
        edit(chatId, m.getMessageId(), header + "\n" + bar(99) + " 99%\n\n…всё ещё 99%. Кто-то очень не хочет, чтобы вы это видели 😬");
        pause(4500);
        edit(chatId, m.getMessageId(), header + "\n" + bar(100) + " 100% 💥");
    }

    private static String bar(int pct) {
        StringBuilder b = new StringBuilder();
        for (int i = 1; i <= 10; i++) b.append(pct >= i * 10 ? "▰" : "▱");
        return b.toString();
    }

    /** Запасной финал, если ролика для этого победителя нет или он не отправился. */
    private void countdown(String chatId) throws InterruptedException {
        for (String s : new String[]{"3️⃣", "2️⃣", "1️⃣"}) {
            say(chatId, s);
            pause(2500);
        }
        say(chatId, "🥁");
        pause(4000);
    }

    static String videoName(YearTitle t) {
        StringBuilder name = new StringBuilder(t.game == Games.loser_of_the_day ? "pidor" : "hero");
        for (Long id : t.winnerIds) name.append("_").append(id);
        return name + ".mp4";
    }

    /** Ролик лежит в <dir>/<год>/pidor_<id>.mp4 или hero_<id>.mp4, при ничьей id через «_» по возрастанию. */
    private boolean sendVideo(YearTitle t, boolean pidor) {
        File dir = new File(videoDir, String.valueOf(t.year)), file = new File(dir, videoName(t));
        File thumb = new File(dir, (pidor ? "pidor" : "hero") + "_thumb.jpg");
        if (!file.isFile()) {
            System.out.println("[ceremony] no video for this result, falling back to text");
            return false;
        }
        return call(() -> {
            SendVideo v = new SendVideo();
            v.setChatId(t.chatId);
            v.setVideo(new InputFile(file, "ceremony.mp4")); // имя файла не должно выдавать победителя
            if (thumb.isFile()) v.setThumbnail(new InputFile(thumb, "thumb.jpg"));
            v.setWidth(1080);
            v.setHeight(1080);
            v.setSupportsStreaming(true);
            v.setCaption(pidor ? "🔊 Звук на полную. Досмотреть до конца обязаны все фигуранты" : "🔊 Звук на полную. Занавес!");
            return sender.execute(v);
        }) != null;
    }

    Message say(String chatId, String html) {
        return call(() -> {
            SendMessage s = new SendMessage(chatId, html);
            s.setParseMode("HTML");
            return sender.execute(s);
        });
    }

    private void edit(String chatId, Integer messageId, String html) {
        call(() -> {
            EditMessageText e = new EditMessageText(html);
            e.setChatId(chatId);
            e.setMessageId(messageId);
            e.setParseMode("HTML");
            return sender.execute(e);
        });
    }

    /** Закреп — по возможности: прав может не быть. */
    private void pin(String chatId, Integer messageId) {
        try {
            PinChatMessage p = new PinChatMessage(chatId, messageId);
            p.setDisableNotification(true);
            sender.execute(p);
        } catch (TelegramApiException e) {
            System.out.println("[ceremony] pin skipped: " + e.getMessage());
        }
    }

    /** До четырёх попыток. На 429 ждём столько, сколько просит Telegram. null — не вышло. */
    private <T> T call(Callable<T> c) {
        for (int attempt = 1; attempt <= 4; attempt++) {
            long waitMs = 2000L * attempt;
            try {
                return c.call();
            } catch (TelegramApiRequestException e) {
                Integer code = e.getErrorCode();
                if (e.getParameters() != null && e.getParameters().getRetryAfter() != null) {
                    waitMs = (e.getParameters().getRetryAfter() + 1) * 1000L;
                } else if (code != null && code >= 400 && code < 500) {
                    System.out.println("[ceremony] rejected: " + e.getMessage());
                    return null;
                }
                System.out.println("[ceremony] attempt " + attempt + " failed: " + e.getMessage());
            } catch (Exception e) {
                System.out.println("[ceremony] attempt " + attempt + " failed: " + e.getMessage());
            }
            try {
                pause(waitMs);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        return null;
    }
}
