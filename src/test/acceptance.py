"""Exercise the packaged application through two consoles and a local model fixture."""
import json
import os
import queue
import re
import subprocess
import tempfile
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

JAR = Path(__file__).resolve().parents[2] / "target/ai-game-npc-1.0.0-SNAPSHOT.jar"
# Neither request can finish until both reach the fixture.
overlap = threading.Barrier(2)
slow_started = threading.Event()
late_finished = threading.Event()


class Model(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_POST(self):
        if self.headers.get("Transfer-Encoding", "").lower() == "chunked":
            body = bytearray()
            while size := int(self.rfile.readline().strip(), 16):
                body.extend(self.rfile.read(size))
                self.rfile.readline()
            self.rfile.readline()
        else:
            body = self.rfile.read(int(self.headers["Content-Length"]))
        messages = json.loads(body)["messages"]
        prompt = messages[0]["content"]
        player = messages[-1]["content"].splitlines()[0].strip()
        role = re.search(r"You play (\w+),", prompt)[1]
        action, target, dialogue = "TALK", "none", role
        if player == "parallel":
            overlap.wait(timeout=2)
            dialogue = role + " concurrent"
        elif player == "slow":
            slow_started.set()
            time.sleep(4)
            action, dialogue = "SHARE_CLUE", "late response"
        elif player == "recall":
            dialogue = "Iris" if "player=My name is Iris" in prompt else "unknown"
        elif player in ("help", "insult"):
            action = player.upper()
        elif player in ("report merchant", "merchant stolen wrong target"):
            action, target = "REPORT_INCIDENT", "guard"
            if role == "Elara" and player == "report merchant" and "Investigation=None" in prompt:
                dialogue = "Reporting to Mira"
            if player == "merchant stolen wrong target":
                target = "merchant"
        elif player == "clue":
            action, dialogue = "SHARE_CLUE", "valid clue"
        decision = json.dumps(dict(action=action, target=target, dialogue=dialogue))
        message = dict(role="assistant", content=decision)
        response = json.dumps(dict(id="test", object="chat.completion", created=1, model="fixture",
                                   choices=[dict(index=0, finish_reason="stop", message=message)])).encode()
        try:
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(response)))
            self.end_headers()
            self.wfile.write(response)
        except OSError:
            if player != "slow":
                raise
        finally:
            if player == "slow":
                late_finished.set()


# Drain JVM output even while the test is waiting for a reply.
class Node:
    def __init__(self, url, seed=""):
        env = dict(os.environ, NPC_MEMORY_PROVIDER="none", NPC_CLUSTER_PORT="0", NPC_CLUSTER_SEED=seed,
                   NPC_CHAT_PROVIDER="openai", OPENAI_API_KEY="local-fixture",
                   NPC_LLM_TIMEOUT_SECONDS="3", SPRING_AI_OPENAI_BASE_URL=url,
                   SPRING_AI_OPENAI_CHAT_BASE_URL=url)
        self.lines = queue.Queue()
        self.log = []
        self.process = subprocess.Popen(["java", "-jar", str(JAR)], env=env,
                                        stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                        stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace")
        threading.Thread(target=self.read, daemon=True).start()

    def read(self):
        for line in self.process.stdout:
            self.log.append(line.rstrip())
            self.lines.put(line)
        self.lines.put(None)

    def expect(self, pattern):
        deadline = time.monotonic() + 25
        while time.monotonic() < deadline:
            try:
                line = self.lines.get(timeout=max(.01, deadline - time.monotonic()))
            except queue.Empty:
                break
            if line is None:
                break
            match = re.search(pattern, line)
            if match:
                return match
        raise AssertionError(pattern + "\n" + "\n".join(self.log[-20:]))

    def send(self, command):
        self.process.stdin.write(command + "\n")
        self.process.stdin.flush()

    def check(self, command, expected):
        self.send(command)
        return self.expect(re.escape(expected))

    def status(self):
        for _ in range(20):
            self.send("status")
            status = self.expect(r"GameManager ([\da-f-]+) at (\S+) \| Up members: (\d+)")
            if status[3] == "2":
                print(status.group())
                return status.groups()
            time.sleep(.3)
        raise AssertionError("Cluster did not converge")


def verify(a, b):
    first = a.status()
    second = b.status()
    assert first == second
    print("PASS  Singleton across two JVMs")
    for role, name in [("guard", "Mira"), ("merchant", "Rowan"), ("villager", "Elara")]:
        a.check(role + " hello", "[TALK] " + name)
    print("PASS  Distinct role prompts")
    a.check("guard My name is Iris", "[TALK] Mira")
    a.check("guard help", "[HELP]")
    b.check("guard recall", "[TALK] Iris")
    # Evict the introduction from recent turns but keep the saved name.
    for index in range(5):
        b.check(f"guard turn{index}", "[TALK] Mira")
    b.check("guard recall", "[TALK] unknown")
    a.check("guard state", "Trust=60 Mood=Grateful Turns=5")
    b.check("guard Do you remember my name?", "Your name is Iris.")
    a.check("merchant Do you remember my name?", "What should I call you?")
    print("PASS  Cross-node name recall after eviction and role isolation")
    b.check("merchant insult", "[INSULT]")
    a.check("merchant state", "Trust=40 Mood=Upset")
    b.check("villager state", "Trust=50 Mood=Neutral")
    print("PASS  Independent trust and mood")
    a.send("guard parallel")
    b.send("merchant parallel")
    a.expect("Mira concurrent")
    b.expect("Rowan concurrent")
    print("PASS  Both requests entered the model before either returned")
    a.check("guard report merchant", "I cannot do that")
    b.check("villager merchant stolen wrong target", "I cannot do that")
    a.check("villager report merchant", "[REPORT_INCIDENT] Reporting to Mira Case closed.")
    b.check("guard state", "Mood=Calm Turns=5 Investigation=Case closed.")
    b.check("merchant state", "Mood=Nervous")
    b.check("villager state", "Mood=Relieved")
    for hop in ["Villager -> Guard", "Guard -> Merchant", "Merchant -> Guard", "Guard -> Villager"]:
        assert sum(hop in line for line in a.log + b.log) == 1, hop
    print("PASS  Four investigation messages and three state updates")
    b.check("villager report merchant", "I cannot do that")
    print("PASS  Rejected wrong role, wrong target and closed case")
    # The late reply must not affect the next turn.
    a.send("guard slow")
    assert slow_started.wait(5)
    a.expect("Model timeout for Mira")
    a.expect("I am Mira")
    b.check("guard next", "[TALK] Mira")
    assert late_finished.wait(5)
    a.check("guard clue", "[SHARE_CLUE] valid clue")
    print("PASS  Timeout fallback, same-NPC recovery and late reply isolation")


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("Run without Python optimization so assertions are enabled")
    nodes = []
    with tempfile.TemporaryDirectory() as data_dir, ThreadingHTTPServer(("127.0.0.1", 0), Model) as server:
        os.environ["NPC_DATA_DIR"] = data_dir
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            url = f"http://127.0.0.1:{server.server_port}"
            nodes.append(Node(url))
            seed = nodes[0].expect(r"Local node: (akka://\S+)")[1]
            nodes.append(Node(url, seed))
            assert nodes[1].expect(r"Local node: (akka://\S+)")[1] != seed
            verify(*nodes)
        finally:
            for node in nodes:
                if node.process.poll() is None:
                    node.send("exit")
            for node in nodes:
                try:
                    node.process.wait(timeout=15)
                except subprocess.TimeoutExpired:
                    node.process.kill()
                    node.process.wait()
            server.shutdown()

