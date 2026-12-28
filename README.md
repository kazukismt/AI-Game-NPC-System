# AI Game NPC System

CSYE 7374 individual project. The console demo features three NPCs (guard, merchant, and villager) in an original village mystery. By default, a single-node Akka Typed cluster runs a Cluster Singleton game manager. Each NPC actor tracks its own conversation state and sends model requests to a worker on the blocking dispatcher.

## Run in PowerShell

For a fresh checkout, use the commands below. To open the browser interface, append `--web` to the Java command and visit http://127.0.0.1:8080. The default scripted mode works without an API key or Docker.

The optional Windows rehearsal scripts (`Start-Rui.ps1` and `Reset-Rui.cmd`) depend on a local demo save and reset archive excluded from Git. The regular console and web launch commands create their own save.

With JDK 21 and Maven installed, open PowerShell in the project folder.

```powershell
mvn clean package
java -jar target/ai-game-npc-1.0.0-SNAPSHOT.jar
```

The default uses local scripted responses. To try the Spring AI OpenAI integration, set the provider and supply your own API key in the same PowerShell session.

```powershell
$env:NPC_CHAT_PROVIDER = "openai"
$env:OPENAI_API_KEY = Read-Host "OpenAI API key"
java -jar target/ai-game-npc-1.0.0-SNAPSHOT.jar
```

You can set `NPC_OPENAI_MODEL` to change the model. Rejected actions return a refusal. A failed or timed-out request uses scripted dialogue. The default deadline is 15 seconds (NPC_LLM_TIMEOUT_SECONDS).

## Verify the Cluster Singleton on two local nodes

Build the JAR once with the command above. Use two PowerShell terminals in the
project folder and leave the first node running while starting the second.
Both nodes use scripted responses for this check.

Terminal A:

```powershell
$env:NPC_CHAT_PROVIDER = "none"
Remove-Item Env:NPC_CLUSTER_SEED -ErrorAction SilentlyContinue
$env:NPC_CLUSTER_PORT = "25521"
java -jar target/ai-game-npc-1.0.0-SNAPSHOT.jar
```

Terminal B:

```powershell
$env:NPC_CHAT_PROVIDER = "none"
$env:NPC_CLUSTER_PORT = "25522"
$env:NPC_CLUSTER_SEED = "akka://NpcGame@127.0.0.1:25521"
java -jar target/ai-game-npc-1.0.0-SNAPSHOT.jar
```

1. Enter `status` in both consoles. Once both show `Up members: 2`, compare
   the reported GameManager UUID and address. They should match even though the
   local node addresses printed at startup differ.
2. Enter `guard hello` in A and `merchant hello` in B. Enter `villager clue`
   in A and repeat it in B. B should say that the villager has already shared
   her clue, showing that both consoles used the same NPC actor state.
3. Type `exit` in both consoles to stop the demo.

## Final presentation walkthrough

Start a fresh OpenAI session as shown above. Enter one line at a time.

```text
guard My name is Iris.
guard What would you do if the village bell rang at midnight?
merchant What would you do if the village bell rang at midnight?
villager What would you do if the village bell rang at midnight?
guard What was my name?
exit
```

Look for validated model actions in the logs. In the December 13 live run, Mira
proposed a guard patrol, Rowan gathered townsfolk, and Elara wanted to peek out
of her window. Mira recalled Iris. Exact wording varies.

Start the two scripted nodes described above. In A, enter the following commands.

```text
guard help
guard state
merchant insult
merchant state
villager report merchant
villager state
```

Trust starts at 50. Show Mira at 60 (Grateful) and Rowan at 40 (Upset).
Follow ReportIncident → Investigate → Evidence → InvestigationResult in the
Singleton host log. The receipt closes the case. In B, enter `guard state`,
`merchant state` and `villager report merchant`. The characters remember the
outcome and the repeat report returns the existing result. Use `status` on
both nodes to compare UUIDs. Exit both consoles.

## Repeatable acceptance checks

Run from the project root with JDK 21, Maven and Python 3.9+.

```powershell
mvn clean package
python -u src/test/acceptance.py
```

The second command runs independently of Maven Surefire. It launches two JVMs
on dynamic loopback ports and uses a local OpenAI-compatible HTTP fixture with
a dummy key. Spring AI, JSON conversion, validation, Akka and the consoles
run through the packaged JAR. A failure exits with a nonzero status.

All eight checks passed on December 13, 2026.

| Check | Evidence |
| --- | --- |
| Singleton | Both consoles reported two Up members, one UUID and one host. |
| Roles | Each prompt identified its own NPC. The live run above checked dialogue. |
| Memory | Iris was recalled across nodes and evicted after five newer turns. |
| State | Guard, merchant and villager trust values were 60, 40 and 50. |
| Cooperation | Four message hops completed and all three NPCs updated their state. |
| Concurrency | A barrier required both model requests to arrive before either could return. |
| Validation | The guard's report, a wrong target and a repeated case were refused. |
| Recovery | A four-second response exceeded a three-second limit. The guard answered again and could still share its clue after the delayed call. |

## Save and restore NPCs

Run the console or web JAR from the same project directory to resume your village.
Akka Persistence journals completed turns and investigation changes by role in
`.npc-data/journal`. Every 50 events per role it saves a snapshot under
`.npc-data/snapshots`. Recovery restores the snapshot and replays later events
without calling the model. The web view shows the full saved conversation. Only the five most recent turns are sent as immediate context. Explicit introductions such as "My name is Iris" update a per-NPC name field, retained across restarts.
The journal and snapshots may contain older dialogue. Keep both directories
together when copying a stopped village. Maven clean leaves them intact.

For a fresh demo, set `$env:NPC_DATA_DIR = "demo-village-2"` to a new directory
before launching. Use the same path for both nodes of one local cluster. Run
only one village cluster per directory. LevelDB is local to one machine and
holds an exclusive lock. Stop all previous processes before restarting.
Unfinished model calls are not resumed. If interrupted mid-investigation,
each NPC recovers its own committed events. Repeat the report if Elara has
not received the result.

Run `python -u src/test/restart.py` after packaging to compare all three
characters across two JVMs. This and the acceptance suite use temporary
directories so they do not change your village.

## Browser demo

Build the JAR as above. In a fresh PowerShell window, run

```powershell
java -jar target/ai-game-npc-1.0.0-SNAPSHOT.jar --web
```

Open http://127.0.0.1:8080 in a browser. Set NPC_WEB_PORT before launch to
change the port. The OpenAI provider settings above also apply to web mode.
Select Mira and click Help. Select Elara and click Report merchant, then
switch to Rowan to inspect the receipt and his mood. Each tab reads the saved conversation from the NPC Actor when selected. All browsers on this server share
one village. Press Ctrl+C in PowerShell to stop the server.

## Long-term memory and retrieval

Start Docker Desktop. The first installation needs a local Qdrant container:

```powershell
docker run -d --name ravenwood-qdrant -p 127.0.0.1:16333:6333 -v ravenwood-memory:/qdrant/storage qdrant/qdrant:latest
```

For the existing installation, run these commands from the project directory
with OPENAI_API_KEY configured:

```powershell
docker start ravenwood-qdrant
$env:NPC_CHAT_PROVIDER = "openai"
$env:NPC_MEMORY_PROVIDER = "openai"
java -jar target/ai-game-npc-1.0.0-SNAPSHOT.jar --web
```

Tell the NPC `Remember: At the lighthouse festival I rescued a lost owl named Nimbus`.
Send six unrelated messages to the same NPC,
then ask "What was the name of the bird I saved during the celebration by the lighthouse?"
The saved turns counter shows the full local history. Server logs show Qdrant saves and hit counts.

With memory enabled, Spring AI sends each new turn and search queries to
OpenAI text-embedding-3-small. Explicit facts, introductions beginning with
"My name is", help, insults, shared clues and completed reports
are indexed for the character the player addressed. Local Qdrant stores text
and 1536-dimensional vectors in ravenwood_v1. Each chat query retrieves up to
three cosine matches scoring at least 0.25, filtered by the absolute save
path and role. Retrieved text goes into the OpenAI chat request. Use a new
save directory for a separate village. Reusing a path also reuses its vector
memory. Only new events recorded while enabled are indexed.

If indexing fails, the Akka journal still saves the turn. Failed vector writes
are logged and are not replayed automatically. Model answers can omit a hit.
In one live test the model failed to associate “beacon tower” with “lighthouse”
even though Qdrant returned the record.

Run `python -u src/test/rag.py` for the live API test. It uses a temporary
village and leaves synthetic vectors in its own namespace per run. It
checks five-turn eviction, JVM restart, role isolation and exact recall of a
random owl name. Normal acceptance tests should run with NPC_MEMORY_PROVIDER
unset or set to none.

## Phase 5.5 — Spring AI tool calling

Use the OpenAI chat setting above. The Web UI includes the same actions as
the following console walkthrough. Start with a new NPC_DATA_DIR for a fresh
case and a full shop.

```text
merchant What do you have in stock?
merchant buy 2 bread
merchant inventory
villager investigate merchant
guard investigation status
```

Rowan starts with eight bread at two gold each and three potions at eight
gold each. The shared player has 20 gold. After this purchase the shop has
six bread and the player holds two bread and 16 gold. Try `merchant buy 3 potions`
to demonstrate insufficient funds.

Lecture 7, Spring AI slide 21, identifies tools/function calling as a chat
model capability. Java routes supported requests to Spring AI @Tool methods.
The model calls a tool and supplies its arguments. The tool checks the role
and exact order, then returns a decision. Only the first tool result per turn
is accepted. Each new buy message is a new order. The merchant actor journals
the updated stock, bag, balance and dialogue together. Investigation uses
the existing villager, guard and merchant messages. A closed case returns
its recorded result. The offline provider uses the same rules locally.

Run `python -u src/test/tools_live.py` with OPENAI_API_KEY configured.
It uses a temporary village, checks four real model calls, then restarts
offline to verify persistence and rejected orders.

## Present the live Actor Message Log

Use a new save for each rehearsal so a previously closed case does not skip
the investigation. In a fresh PowerShell window in the project folder:

```powershell
$env:NPC_DATA_DIR = Join-Path $env:TEMP ([guid]::NewGuid().ToString())
$env:NPC_CHAT_PROVIDER = "none"
$env:NPC_MEMORY_PROVIDER = "none"
java -jar target/ai-game-npc-1.0.0-SNAPSHOT.jar --web
```

Open http://127.0.0.1:8080 and select NPC only, then Elara and Investigate
merchant. Pause after the four messages appear. Explain ReportIncident,
Investigate, Evidence and InvestigationResult in order. Select All messages
to show GameManager routing and the worker. Resume to see new activity.

The page polls the Singleton every 500 ms. Its in-memory log retains the
latest 120 entries, with UTC timestamps and no dialogue text. Pausing freezes
the display only. Restarting the Singleton starts a new log.
