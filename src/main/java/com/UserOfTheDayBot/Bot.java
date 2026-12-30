package com.UserOfTheDayBot;

import com.UserOfTheDayBot.enums.Commands;
import com.UserOfTheDayBot.enums.DBColumns;
import com.UserOfTheDayBot.enums.Games;
import org.telegram.telegrambots.bots.TelegramLongPollingBot;
import org.telegram.telegrambots.meta.api.methods.commands.SetMyCommands;
import org.telegram.telegrambots.meta.api.objects.commands.BotCommand;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;

import com.UserOfTheDayBot.exceptions.existedUserException;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class Bot extends TelegramLongPollingBot {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ConcurrentHashMap<String, Object> CHAT_LOCKS = new ConcurrentHashMap<String, Object>();
    private final AppConfig config;
    private final Ceremony ceremony;
    // Показы церемонии идут строго по одному и долго (минуты), поэтому в отдельном потоке.
    private final ExecutorService stage = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "uotd-stage");
        t.setDaemon(true);
        return t;
    });
    // Титулы, уже поставленные в очередь на показ (чтобы полночь или рестарт не задвоили).
    private final Set<String> queuedShows = ConcurrentHashMap.newKeySet();
    // Чаты, где сейчас идёт церемония, и розыгрыши, которые попросили во время неё.
    private final Map<String, Set<Games>> onStage = new ConcurrentHashMap<String, Set<Games>>();
    // Daemon scheduler — смена года в полночь и полдень 1 января (BOT_TIMEZONE)
    // и daily-refresh для LLM-suspense. Daemon thread, чтоб не держал JVM сам.
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "uotd-scheduler");
        t.setDaemon(true);
        return t;
    });

    // LLM-сгенерённые suspense-цепочки для /run и /pidor. Обновляются на старте
    // и в полночь BOT_TIMEZONE. null → используется хардкод-фоллбек.
    private volatile String[] llmUserSuspense;
    private volatile String[] llmLoserSuspense;

    //class for sending messages with delay
    class TimerSendingTask extends TimerTask {
        private String message;
        private String chatId;

        TimerSendingTask(String chatId, String message) {
            this.chatId = chatId;
            this.message = message;
        }

        @Override
        public void run() {
            sendMsg(chatId, message);
        }
    }

    private final String[] messagesForUserOfTheDay = {
            "\uD83C\uDF89 Сегодня красавчик дня - ",
            "ВНИМАНИЕ \uD83D\uDD25",
            "Ищем красавчика в этом чате",
            "Гадаем на бинарных опционах \uD83D\uDCCA",
            "Анализируем лунный гороскоп \uD83C\uDF16",
            "Лунная призма дай мне силу \uD83D\uDCAB",
            "СЕКТОР ПРИЗ НА БАРАБАНЕ \uD83C\uDFAF"
    };
    private final String[] messagesForLoserOfTheDay = {
            "\uD83C\uDF89 Сегодня пидор \uD83C\uDF08 дня - ",
            "ВНИМАНИЕ \uD83D\uDD25",
            "ФЕДЕРАЛЬНЫЙ \uD83D\uDD0D РОЗЫСК ПИДОРА \uD83D\uDEA8",
            "4 - спутник запущен \uD83D\uDE80",
            "3 - сводки Интерпола проверены \uD83D\uDE93",
            "2 - твои друзья опрошены \uD83D\uDE45",
            "1 - твой профиль в соцсетях проанализирован \uD83D\uDE40"

    };

    public Bot(AppConfig config) {
        this.config = config;
        this.ceremony = new Ceremony(this, config.getCeremonyDir());
        closeFinishedYears();
        schedulePendingShows();
        scheduleYearTurn();
        refreshLlmSuspenseAsync();
        scheduleDailyLlmRefresh();
    }

    private static final String USER_SUSPENSE_PROMPT =
            "Сгенерируй ровно 6 коротких русских suspense-фраз для бота, который " +
            "выбирает «красавчика дня» в Telegram-чате друзей. Стиль: ироничный, " +
            "мемный, интернет-абсурд, как «гадаем на бинарных опционах», «лунный " +
            "гороскоп», «лунная призма», «сектор приз на барабане». Тон бодрый, без " +
            "оскорблений.\n\n" +
            "Каждая фраза — 2–10 слов, ровно с 1–2 emoji в любом месте строки. Не " +
            "повторяй приведённые выше примеры дословно, придумай новые.\n\n" +
            "Вывод: РОВНО 6 строк, по одной фразе на строку, БЕЗ нумерации, БЕЗ " +
            "кавычек, БЕЗ объяснений, БЕЗ заголовков.";

    private static final String LOSER_SUSPENSE_PROMPT =
            "Сгенерируй ровно 6 коротких русских suspense-фраз для бота, который " +
            "выбирает «пидора дня» (это шуточная игра в Telegram-чате друзей, " +
            "никакой настоящей агрессии, дружеский абсурд). Стиль: «федеральный " +
            "розыск пидора», «сводки Интерпола проверены», «спутник запущен», " +
            "отсчёт «4… 3… 2… 1…», ФБР, ЦРУ, досье, ориентировки, наблюдение, " +
            "ракеты, спецназ, расследование.\n\n" +
            "Каждая фраза — 2–10 слов, ровно с 1–2 emoji в любом месте строки. Не " +
            "повторяй приведённые примеры дословно.\n\n" +
            "Вывод: РОВНО 6 строк, по одной фразе на строку, БЕЗ нумерации, БЕЗ " +
            "кавычек, БЕЗ объяснений, БЕЗ заголовков.";

    /** Сгенерировать обе цепочки в фоне. Не блокирует /run и /pidor — пока
     *  цепочка не получена, бот использует хардкод-фоллбек. */
    private void refreshLlmSuspenseAsync() {
        if (config.getOpenrouterApiKey() == null || config.getOpenrouterApiKey().isEmpty()) {
            System.out.println("[llm] OPENROUTER_API_KEY not set, suspense generation disabled");
            return;
        }
        Thread t = new Thread(() -> {
            String[] user = LlmClient.generateLines(
                    config.getOpenrouterApiKey(), config.getOpenrouterModel(),
                    USER_SUSPENSE_PROMPT, 6, 20);
            if (user != null) llmUserSuspense = user;
            String[] loser = LlmClient.generateLines(
                    config.getOpenrouterApiKey(), config.getOpenrouterModel(),
                    LOSER_SUSPENSE_PROMPT, 6, 20);
            if (loser != null) llmLoserSuspense = loser;
            System.out.println("[llm] suspense refreshed: user=" + (user != null) + ", loser=" + (loser != null));
        }, "llm-suspense-refresh");
        t.setDaemon(true);
        t.start();
    }

    /** Раз в сутки в 00:00 BOT_TIMEZONE перегенерить suspense — иначе при
     *  uptime'е в недели бот будет крутить один и тот же набор. */
    private void scheduleDailyLlmRefresh() {
        if (config.getOpenrouterApiKey() == null || config.getOpenrouterApiKey().isEmpty()) {
            return;
        }
        ZoneId zone = ZoneId.of(config.getBotTimezone());
        ZonedDateTime now = ZonedDateTime.now(zone);
        ZonedDateTime nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay(zone);
        long delayMs = ChronoUnit.MILLIS.between(now, nextMidnight);
        if (delayMs <= 0) delayMs = 60_000;
        scheduler.scheduleAtFixedRate(this::refreshLlmSuspenseAsync,
                delayMs, 24L * 60 * 60 * 1000, TimeUnit.MILLISECONDS);
        System.out.println("[llm] daily suspense refresh scheduled, first at " + nextMidnight);
    }

    /** Собрать эффективный массив для анимации: [0] всегда хардкод (шаблон с
     *  именем победителя), [1..N-1] — из LLM-кэша если есть, иначе хардкод. */
    private String[] effectiveMessages(String[] hardcoded, String[] llm) {
        if (llm == null || llm.length == 0) return hardcoded;
        String[] result = new String[1 + llm.length];
        result[0] = hardcoded[0];
        System.arraycopy(llm, 0, result, 1, llm.length);
        return result;
    }

    // ───────────── Церемония года ─────────────
    // Титул известен сразу после розыгрыша 31 декабря: год по этой игре закрывается тут же, под локом чата
    // (итог в year_titles, счётчики в ноль), и церемония стартует следом. Что 31-го не крутили, закрывает
    // полночь, а показывает полдень 1 января. Розыгрыши после закрытия идут уже в новый год.

    /** Закрыть год по игре, если пора. Вызывать под локом чата. */
    private YearTitle closeYearIfDue(DBHandler db, String chatId, Games game, LocalDate today) {
        int year = YearTitle.yearToClose(db.getLastRunDay(chatId, game), today);
        if (year < 0) return null;
        YearTitle title = YearTitle.of(chatId, game, year, db.getListOfPlayers(chatId));
        return title != null && db.closeYear(title) ? title : null;
    }

    private void closeFinishedYears() {
        LocalDate today = now().toLocalDate();
        DBHandler db = new DBHandler(config);
        try {
            for (String chatId : db.getAllChatIds()) {
                synchronized (CHAT_LOCKS.computeIfAbsent(chatId, k -> new Object())) {
                    for (Games game : Games.values()) {
                        YearTitle t = closeYearIfDue(db, chatId, game, today);
                        if (t != null) System.out.println("[year] closed " + t.year + " for " + game);
                    }
                }
            }
        } finally {
            db.closeConnection();
        }
    }

    /** Все необъявленные титулы: прошлогодние — в 12:00 1 января, прерванные рестартом или опоздавшие — сразу. */
    private void schedulePendingShows() {
        DBHandler db = new DBHandler(config);
        List<YearTitle> pending;
        try {
            pending = db.getPendingTitles();
        } finally {
            db.closeConnection();
        }
        ZonedDateTime now = now();
        for (YearTitle t : pending) {
            ZonedDateTime noon = LocalDate.of(t.year + 1, 1, 1).atTime(12, 0).atZone(zone());
            boolean nextDay = now.getYear() > t.year;
            long delayMs = nextDay ? Math.max(Ceremony.scaled(5000), ChronoUnit.MILLIS.between(now, noon)) : Ceremony.scaled(5000);
            queueShow(t, nextDay, delayMs);
        }
    }

    private void queueShow(YearTitle t, boolean nextDay, long delayMs) {
        if (!queuedShows.add(t.chatId + "|" + t.game + "|" + t.year)) return;
        System.out.println("[year] show of " + t.game + " " + t.year + " in " + delayMs / 1000 + "s");
        scheduler.schedule(() -> stage.execute(() -> runShow(t, nextDay)), delayMs, TimeUnit.MILLISECONDS);
    }

    private void runShow(YearTitle t, boolean nextDay) {
        onStage.putIfAbsent(t.chatId, ConcurrentHashMap.newKeySet());
        boolean morePending = false;
        try {
            ceremony.show(t, nextDay);
            DBHandler db = new DBHandler(config);
            int titles;
            try {
                db.markAnnounced(t);
                titles = db.countTitles(t.chatId, t.year);
                for (YearTitle p : db.getPendingTitles()) morePending |= p.chatId.equals(t.chatId) && p.year == t.year;
            } finally {
                db.closeConnection();
            }
            Ceremony.pause(6000);
            boolean pidor = t.game == Games.loser_of_the_day;
            boolean otherAsked = !onStage.get(t.chatId).isEmpty();
            if (morePending) {
                ceremony.say(t.chatId, "Не расходимся. Остался второй конверт ✉️");
                Ceremony.pause(40_000);
            } else if (titles < 2 && now().toLocalDate().getYear() == t.year && !otherAsked) {
                ceremony.say(t.chatId, (pidor ? "👑 А вот красавчик " : "🌈 А вот пидор ") + t.year + " года ещё не выбран. Жмите "
                        + (pidor ? "/run" : "/pidor") + " сегодня, и узнаем сразу. Не крутанёте — объявлю завтра в 12:00 ⏰");
            } else if (!otherAsked) {
                ceremony.say(t.chatId, "🎊 <b>Стартует розыгрыш " + (t.year + 1) + "!</b> 🎊\nСчётчики обнулены, шансы снова равны. Всем удачи 🍾");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable e) {
            e.printStackTrace();
        } finally {
            // Следом идёт второй конверт — отложенные розыгрыши подождут и его.
            Set<Games> asked = morePending ? null : onStage.remove(t.chatId);
            if (asked != null) for (Games g : asked) runGame(t.chatId, g);
        }
    }

    /** Полночь 1 января: закрыть то, что 31-го не крутили, поздравить чаты и назначить полдень. */
    private void scheduleYearTurn() {
        ZonedDateTime now = now();
        final int year = now.getYear();
        ZonedDateTime target = LocalDate.of(year + 1, 1, 1).atStartOfDay(zone());
        long delayMs = ChronoUnit.MILLIS.between(now, target) + 500;
        scheduler.schedule(() -> {
            try {
                if (now().getYear() == year) return; // сработал раньше полуночи — finally переназначит
                closeFinishedYears();
                stage.execute(() -> greetNewYear(year));
                schedulePendingShows();
            } catch (Throwable e) {
                e.printStackTrace();
            } finally {
                scheduleYearTurn();
            }
        }, delayMs, TimeUnit.MILLISECONDS);
        System.out.println("[year] year turn scheduled for " + target + " (in " + delayMs / 1000 + "s)");
    }

    private void greetNewYear(int finishedYear) {
        DBHandler db = new DBHandler(config);
        try {
            List<YearTitle> pending = db.getPendingTitles();
            for (String chatId : db.getAllChatIds()) {
                if (db.countTitles(chatId, finishedYear) == 0) continue;
                boolean pidor = false, hero = false;
                for (YearTitle t : pending) {
                    if (!t.chatId.equals(chatId) || t.year != finishedYear) continue;
                    if (t.game == Games.loser_of_the_day) pidor = true; else hero = true;
                }
                String who = pidor && hero ? "пидора и красавчика" : pidor ? "пидора" : "красавчика";
                ceremony.say(chatId, "🎆🎇✨🎆🎇✨🎆🎇✨\n\n<b>С НОВЫМ " + (finishedYear + 1) + " ГОДОМ!</b> 🎄🥂\n\n🎆🎇✨🎆🎇✨🎆🎇✨"
                        + (pidor || hero ? "\n\nСегодня в 12:00 объявляю " + who + " " + finishedYear + " года. Не проспите 😏" : ""));
            }
        } finally {
            db.closeConnection();
        }
    }

    private ZoneId zone() {
        return ZoneId.of(config.getBotTimezone());
    }

    /** Сдвиг часов, секунды. Меняет только сценарный тест. */
    static volatile long clockShiftSeconds = 0;

    private ZonedDateTime now() {
        return ZonedDateTime.now(zone()).plusSeconds(clockShiftSeconds);
    }

    public void configureCommands() throws TelegramApiException {
        List<BotCommand> commands = new ArrayList<BotCommand>();
        commands.add(new BotCommand("reg", "чтобы участвовать в розыгрыше"));
        commands.add(new BotCommand("delete", "чтобы сбежать с поля боя"));
        commands.add(new BotCommand("run", "запустить барабан усатого чтобы узнать красавчика дня"));
        commands.add(new BotCommand("pidor", "узнай кто пидор дня"));
        commands.add(new BotCommand("stats", "результаты игры Красавчик"));
        commands.add(new BotCommand("pidorstats", "результаты игры Пидор дня"));
        execute(new SetMyCommands(commands, null, null));
    }

    /*method that gets a message
    * then handles it and does action according to command
     */
    public void onUpdateReceived(Update update) {
        if (update == null || !update.hasMessage() || !update.getMessage().hasText()) {
            return;
        }

        String message = update.getMessage().getText();
        if(!message.startsWith("/")){
            return;
        }
        int commandEnd = message.lastIndexOf("@" + getBotUsername());
        if(commandEnd == -1){
            commandEnd = message.length();
        }

        Commands command;
        try {
            command = Commands.valueOf(message.substring(1, commandEnd));
        } catch (IllegalArgumentException e) {
            return;
        }

        String chatId = update.getMessage().getChatId().toString();
        switch (command) {
            case run:
                runGame(chatId, Games.user_of_the_day);
                break;
            case reg:
                addUserInGame(chatId, update.getMessage().getFrom());
                break;
            case delete:
                removeUserFromGame(chatId, update.getMessage().getFrom());
                break;
            case stats:
            case stat_user:
                sendStatisticOfTheGame(chatId,Games.user_of_the_day);
                break;
            case pidor:
                runGame(chatId,Games.loser_of_the_day);
                break;
            case pidorstats:
            case stat_pidor:
                sendStatisticOfTheGame(chatId,Games.loser_of_the_day);
                break;
            default:
                break;
        }
    }


    void runGame(String chatId,Games game){
        // Per-chat lock: guarantees only one /run or /pidor for a given chat is in flight at a time.
        // Without this, two simultaneous commands could both pass the "is the same day" check,
        // pick different winners, double-increment counters, and emit two announcements.
        Object lock = CHAT_LOCKS.computeIfAbsent(chatId, k -> new Object());
        synchronized (lock) {
            DBHandler dbHandler = new DBHandler(config);
            try {
                final LocalDate todayDate = now().toLocalDate();
                final long today = todayDate.toEpochDay();
                // Первый розыгрыш нового года мог опередить полночный запуск: старый год закрываем до него.
                closeYearIfDue(dbHandler, chatId, game, todayDate);
                List<UserForBD> usersInGame = dbHandler.getListOfPlayers(chatId);
                String[] messages;
                if (usersInGame.size() == 0) {
                    sendMsg(chatId,"Нет игроков");
                    return;
                }
                Set<Games> asked = onStage.get(chatId);
                if (asked != null && dbHandler.getLastRunDay(chatId, game) != today) {
                    if (asked.add(game)) sendMsg(chatId, "🤫 Тихо, идёт церемония! Барабан крутану сразу после неё");
                    return;
                }
                switch (game){
                    case user_of_the_day:
                        if (dbHandler.isTheSameDayRunning(chatId,today, DBColumns.user_of_the_day_run_day)) {
                            sendMsg(chatId,messagesForUserOfTheDay[0] + dbHandler.getWinnerOfTheGame(chatId,Games.user_of_the_day));
                            return;
                        }
                        messages = effectiveMessages(messagesForUserOfTheDay, llmUserSuspense);
                        break;
                    case loser_of_the_day:
                        if (dbHandler.isTheSameDayRunning(chatId,today, DBColumns.loser_of_the_day_run_day)) {
                            sendMsg(chatId, messagesForLoserOfTheDay[0] + dbHandler.getWinnerOfTheGame(chatId,Games.loser_of_the_day));
                            return;
                        }
                        messages = effectiveMessages(messagesForLoserOfTheDay, llmLoserSuspense);
                        break;
                    default:
                        messages = null;
                }
                Timer timer = new Timer();
                int MESSAGE_DELAY = 1500;
                for(int  i = 1; i < messages.length; i++){
                    timer.schedule(new TimerSendingTask(chatId,messages[i]),MESSAGE_DELAY*i);
                }
                int i = RANDOM.nextInt(usersInGame.size());
                UserForBD winner = usersInGame.get(i);
                timer.schedule(new TimerSendingTask(chatId, messages[0] + winner.getNotificationName()),
                        MESSAGE_DELAY*messages.length);
                dbHandler.setWinnerAndDayRunning(chatId,winner,today,game);

                YearTitle title = closeYearIfDue(dbHandler, chatId, game, todayDate);
                if (title != null) { // это был розыгрыш 31 декабря
                    onStage.putIfAbsent(chatId, ConcurrentHashMap.newKeySet());
                    queueShow(title, false, Ceremony.scaled(MESSAGE_DELAY * messages.length + 7000L));
                }
            } finally {
                dbHandler.closeConnection();
            }
        }
    }
    private void addUserInGame(String chatId, User user){
        DBHandler dbHandler = new DBHandler(config);
        try {
            dbHandler.registration(chatId, user);
        }catch (existedUserException e){
            sendMsg(chatId, "Ты уже в игре");
            return;
        } finally {
            dbHandler.closeConnection();
        }
        sendMsg(chatId, user.getFirstName() + ", Ты в игре");
    }

    private void removeUserFromGame(String chatId, User user){
        DBHandler dbHandler = new DBHandler(config);
        boolean removed;
        try {
            removed = dbHandler.removeRegistration(chatId, user);
        } finally {
            dbHandler.closeConnection();
        }

        if (removed) {
            sendMsg(chatId, user.getFirstName() + ", Ты вышел из игры");
        } else {
            sendMsg(chatId, "Тебя нет в игре");
        }
    }

    private void sendStatisticOfTheGame(String chatId,Games game) {
        String message = null;
        StringBuilder statisticUserOfTheDay = null;
        DBHandler dbHandler = new DBHandler(config);
        try {
            int i=1;
            List<UserForBD> users = dbHandler.getListOfPlayers(chatId);
            switch (game){
                case user_of_the_day:
                    message = "\uD83C\uDF89 Результаты Красавчик Дня\n";
                    statisticUserOfTheDay = new StringBuilder(message);
                    users.sort((left, right) -> Integer.compare(right.getUserDayCounter(), left.getUserDayCounter()));
                    for (UserForBD user : users) {
                        statisticUserOfTheDay.append(i++ + ")" + user.getNotificationName() +" - " +user.getUserDayCounter()  + " раз(а)\n");
                    }
                    break;
                case loser_of_the_day:
                    message = "Результаты игры \uD83C\uDF08Пидор Дня\n";
                    statisticUserOfTheDay = new StringBuilder(message);
                    users.sort((left, right) -> Integer.compare(right.getLoserDayCounter(), left.getLoserDayCounter()));
                    for (UserForBD user : users) {
                        statisticUserOfTheDay.append(i++ + ")" + user.getNotificationName() +" - " +user.getLoserDayCounter()  + " раз(а)\n");
                    }
                    break;
            }
        } finally {
            dbHandler.closeConnection();
        }
        sendMsg(chatId, statisticUserOfTheDay.toString());
    }

    //method for sending messages in the chat
    private synchronized void sendMsg(String chatId, String s) {
        SendMessage sendMessage = new SendMessage();
        sendMessage.enableMarkdown(true);
        sendMessage.setChatId(chatId);
        sendMessage.setText(s);
        try {
            execute(sendMessage);
        } catch (TelegramApiException e) {
            // Чаще всего это «can't parse entities»: текст (например, фраза от
            // LLM или имя игрока) содержит незакрытый Markdown-спецсимвол.
            // Откатываемся на plain-text — лучше отправить без форматирования,
            // чем потерять сообщение и порвать анимацию.
            SendMessage plain = new SendMessage();
            plain.setChatId(chatId);
            plain.setText(s);
            try {
                execute(plain);
            } catch (TelegramApiException e2) {
                e2.printStackTrace();
            }
        }
    }
    //method returns signed up username of bot
    public String getBotUsername() {
        return config.getBotUsername();
    }

    @Override
    public String getBotToken() {
        return config.getBotToken();
    }
}
