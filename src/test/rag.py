"""Opt-in live test with synthetic data, local Qdrant and OpenAI."""
import os
import re
import subprocess
import tempfile
import uuid
from pathlib import Path

JAR = Path(__file__).resolve().parents[2] / "target/ai-game-npc-1.0.0-SNAPSHOT.jar"


# Scripted setup still needs embeddings.
def run(directory, commands, chat):
    env = dict(os.environ, NPC_DATA_DIR=directory, NPC_CHAT_PROVIDER=chat,
               NPC_MEMORY_PROVIDER="openai", NPC_CLUSTER_PORT="0", NPC_CLUSTER_SEED="")
    result = subprocess.run(["java", "-jar", str(JAR)], env=env, input="\n".join(commands + ["exit", ""]),
                            text=True, capture_output=True, timeout=120, encoding="utf-8", errors="replace")
    for line in result.stdout.splitlines():
        if any(name in line for name in ("Qdrant", "memory unavailable", "[TALK]", "Validated model", "Caused by:")):
            print(line)
    assert result.returncode == 0, result.stdout[-1500:]
    return result.stdout


with tempfile.TemporaryDirectory() as directory:
    # Use a unique name so an older run cannot satisfy this check.
    code = "AZURE" + uuid.uuid4().hex[:6].upper()
    first = run(directory, [f"guard At the lighthouse festival I rescued a lost owl named {code}."]
                + [f"guard weather today {i}" for i in range(6)] + ["guard state"], "none")
    assert "Qdrant saved guard" in first
    assert code not in first.split("Turns=5")[-1] and "Turns=5" in first
    question = " What was the name of the bird I saved during the celebration by the lighthouse? Say unknown if unsure."
    # Only the guard heard the story.
    second = run(directory, ["guard state", "merchant" + question, "guard" + question], "openai")
    assert "Qdrant retrieved 0 memories for merchant" in second
    assert re.search(r"Qdrant retrieved [1-3] memories for guard", second)
    replies = re.findall(r"\[TALK\] (.*)", second)
    assert len(replies) == 3 and all(code not in text for text in replies[:2])
    assert code in replies[2]
    print("PASS  Recall after eviction and restart, isolated by NPC")

