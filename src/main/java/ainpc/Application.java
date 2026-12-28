package ainpc;

import akka.actor.AddressFromURIString;
import akka.actor.typed.ActorSystem;
import akka.actor.typed.javadsl.Behaviors;
import akka.cluster.typed.Cluster;
import akka.cluster.typed.ClusterSingleton;
import akka.cluster.typed.Join;
import akka.cluster.typed.SingletonActor;
import ainpc.actor.GameManagerActor;
import ainpc.service.LLMService;
import ainpc.ui.ConsoleUI;
import ainpc.ui.WebUI;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class Application {
    public static void main(String[] args) throws Exception {
        try (var spring = SpringApplication.run(Application.class, args)) {
            var system = ActorSystem.create(Behaviors.empty(), "NpcGame");
            try {
                var cluster = Cluster.get(system);
                // Without a seed this node starts its own cluster.
                String seed = System.getenv("NPC_CLUSTER_SEED");
                if (seed == null || seed.isBlank()) {
                    cluster.manager().tell(Join.create(cluster.selfMember().address()));
                } else {
                    cluster.manager().tell(Join.create(AddressFromURIString.parse(seed)));
                }
                System.out.println("Local node: " + cluster.selfMember().address());
                var manager = ClusterSingleton.get(system).init(SingletonActor.of(
                        GameManagerActor.create(spring.getBean(LLMService.class),
                                spring.getBean(ainpc.service.LongTermMemory.class)),
                        "game-manager"));
                if (java.util.Arrays.asList(args).contains("--web")) {
                    new WebUI(manager, system.scheduler()).run();
                } else {
                    new ConsoleUI().run(manager, system.scheduler());
                }
            } finally {
                // Let workers finish before Spring closes their dependencies.
                system.terminate();
                system.getWhenTerminated().toCompletableFuture().get();
            }
        }
    }
}
