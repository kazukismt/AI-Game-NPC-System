package ainpc.ui;

import java.time.Duration;
import java.util.Locale;
import java.util.Scanner;
import java.util.concurrent.ExecutionException;

import akka.actor.typed.ActorRef;
import akka.actor.typed.Scheduler;
import akka.actor.typed.javadsl.AskPattern;
import ainpc.message.GameCommand;
import ainpc.model.GameEvent;
import ainpc.model.NPCDecision;

public final class ConsoleUI {
    public void run(ActorRef<GameCommand> manager, Scheduler scheduler) throws InterruptedException {
        System.out.println("Talk to the guard, merchant, or villager.");
        System.out
                .println("Example: guard Do you have a clue?  |  Type status for cluster information or exit to quit.");
        try (Scanner scanner = new Scanner(System.in)) {
            while (true) {
                System.out.print("> ");
                if (!scanner.hasNextLine()) {
                    return;
                }
                String line = scanner.nextLine().strip();
                if (line.equalsIgnoreCase("exit")) {
                    return;
                }
                if (line.isEmpty()) {
                    continue;
                }
                // Keep the rest of the line as one message.
                String[] input = line.split("\\s+", 2);
                if (input.length < 2) {
                    if (line.equalsIgnoreCase("status")) {
                        try {
                            String status = AskPattern.<GameCommand, String>ask(manager,
                                    GameCommand.Status::new, Duration.ofSeconds(10), scheduler)
                                    .toCompletableFuture().get();
                            System.out.println(status);
                        } catch (ExecutionException exception) {
                            System.out.println("The GameManager did not respond in time.");
                        }
                        continue;
                    }
                    System.out.println("Enter an NPC name followed by your message.");
                    continue;
                }
                var event = new GameEvent(input[1]);
                try {
                    NPCDecision decision = AskPattern.<GameCommand, NPCDecision>ask(manager,
                            replyTo -> new GameCommand.Interact(input[0].toLowerCase(Locale.ROOT),
                                    event, replyTo),
                            Duration.ofSeconds(60), scheduler)
                            .toCompletableFuture().get();
                    System.out.printf("[%s] %s%n", decision.action(), decision.dialogue());
                } catch (ExecutionException exception) {
                    System.out.println("The NPC did not respond in time. Try again.");
                }
            }
        }
    }
}
