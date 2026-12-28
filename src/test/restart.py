"""Verify event replay and snapshot recovery with two independent JVM launches."""
import os
import re
import subprocess
import tempfile
from pathlib import Path

JAR = Path(__file__).resolve().parents[2] / "target/ai-game-npc-1.0.0-SNAPSHOT.jar"


def run(directory, commands):
    env = dict(os.environ, NPC_MEMORY_PROVIDER="none", NPC_DATA_DIR=directory, NPC_CHAT_PROVIDER="none",
               NPC_CLUSTER_SEED="", NPC_CLUSTER_PORT="0")
    result = subprocess.run(["java", "-jar", str(JAR)], env=env, capture_output=True,
                            input="\n".join(commands + ["exit", ""]), timeout=45,
                            text=True, encoding="utf-8", errors="replace")
    log = result.stdout + result.stderr
    states = re.findall(r"\[TALK\] ((?:Mira|Rowan|Elara) Trust=.*)", log)
    if result.returncode or len(states) != 3:
        raise AssertionError(log[-5000:])
    return states, log


with tempfile.TemporaryDirectory() as directory:
    inspect = ["guard state", "merchant state", "villager state"]
    # Force a snapshot, then add events that recovery must replay.
    commands = ["guard My name is Iris."] + [f"guard turn{i}" for i in range(51)]
    commands += ["guard help", "guard clue", "merchant insult", "villager report merchant"]
    before, _ = run(directory, commands + inspect)
    assert "Trust=60 Mood=Calm Turns=5 Investigation=Case closed" in before[0]
    assert "Trust=40 Mood=Nervous" in before[1]
    assert "Mood=Relieved" in before[2]
    assert list((Path(directory) / "snapshots").glob("snapshot-*"))
    after, log = run(directory, inspect + ["guard Do you remember my name?", "guard Call me Robin.", "guard What is my name?", "guard clue", "villager report merchant"])
    assert "Iris" not in before[0]  # Console state shows only recent context.
    assert "Your name is Iris." in log and "Your name is Robin." in log
    assert before == after, (before, after)
    assert "already shared my clue" in log and "Villager -> Guard" not in log
    print("PASS  Restored all three NPCs across JVM restarts, including snapshot and later events")
    for state in after:
        print(state.split(" [Turn")[0])
