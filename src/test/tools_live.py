"""Run live Spring AI tools, then reopen the same save offline."""
import os
import subprocess
import tempfile
from pathlib import Path

jar = Path(__file__).resolve().parents[2] / "target/ai-game-npc-1.0.0-SNAPSHOT.jar"


def run(directory, provider, commands):
    env = dict(os.environ, NPC_CHAT_PROVIDER=provider, NPC_MEMORY_PROVIDER="none",
               NPC_DATA_DIR=directory, NPC_CLUSTER_PORT="0", NPC_CLUSTER_SEED="")
    result = subprocess.run(["java", "-jar", str(jar)], env=env, text=True,
                            input="\n".join(commands + ["exit", ""]), capture_output=True,
                            encoding="utf-8", errors="replace", timeout=150)
    for line in result.stdout.splitlines():
        if any(key in line for key in ("Tool ", "[TRADE]", "[INVENTORY]", "[REPORT_INCIDENT]",
                                       "[INVESTIGATION_STATUS]", "[TALK]", "ERROR")):
            print(line)
    assert result.returncode == 0
    return result.stdout


with tempfile.TemporaryDirectory() as directory:
    # Check the tool log as well as the reply.
    live = run(directory, "openai", ["merchant What do you have in stock?", "merchant buy 2 bread",
                                     "villager investigate merchant", "guard investigation status"])
    for expected in ("Tool inventory for merchant returned INVENTORY", "Tool trade for merchant returned TRADE",
                     "Tool investigate for villager returned REPORT_INCIDENT", "[INVESTIGATION_STATUS] Case closed",
                     "gold=16, bread=2", "Stock: bread=8"):
        assert expected in live, expected
    # Reopen the same shop and verify failed orders leave balances unchanged.
    offline = run(directory, "none", ["merchant buy 9 bread", "merchant buy 3 potions", "guard buy 1 bread",
                                      "merchant buy 0 bread", "merchant inventory", "villager investigate merchant"])
    for expected in ("Not enough stock", "Not enough gold", "Only the merchant", "Quantity must be positive",
                     "Stock: bread=6", "gold=16, bread=2", "[INVESTIGATION_STATUS] Case closed"):
        assert expected in offline, expected
    assert "[TRADE]" not in offline
    print("PASS  Live tool calls, persisted trade, invalid requests and closed case")
