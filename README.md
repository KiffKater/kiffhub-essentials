<div align="center">

# 🌿 KiffHub Essentials

**A lightweight Fabric server mod for Minecraft 1.21.1**

[![Minecraft](https://img.shields.io/badge/Minecraft-1.21.1-62b47a?style=flat-square&logo=minecraft&logoColor=white)](https://minecraft.net)
[![Fabric](https://img.shields.io/badge/Fabric-Loader-b97a57?style=flat-square)](https://fabricmc.net)
[![Java](https://img.shields.io/badge/Java-21-ED8B00?style=flat-square&logo=openjdk&logoColor=white)](https://adoptium.net)
[![License](https://img.shields.io/badge/License-CC0--1.0-lightgrey?style=flat-square)](LICENSE)

*Quality-of-life commands for the KiffHub SMP – teleport requests, democratic votes and more.*

</div>

---

## ✨ Features

| Feature | Commands | Beschreibung |
|---------|----------|-------------|
| 🚀 **TPA System** | `/tpa`, `/tph`, `/tpaccept`, `/tpdeny`, `/tpcancel` | Teleport-Anfragen zwischen Spielern mit 5-Sekunden Countdown |
| 🎲 **Random Teleport** | `/tpr` | Zufällige Teleportation in der Oberwelt (10-Min. Cooldown) |
| 🗳️ **Vote System** | `/vote time`, `/vote weather`, `/vote accept/decline/cancel` | Demokratische Abstimmungen für Zeit und Wetter |

---

## 📦 Commands

### 🚀 Teleport (TPA)

| Befehl | Beschreibung |
|--------|-------------|
| `/tpa <Spieler>` | Sendet eine Anfrage, zum Spieler zu teleportieren |
| `/tph <Spieler>` | Bittet einen Spieler, zu dir zu teleportieren |
| `/tpaccept` | Nimmt eine eingehende Teleport-Anfrage an |
| `/tpdeny` | Lehnt eine eingehende Teleport-Anfrage ab |
| `/tpcancel` | Bricht die eigene Anfrage oder den laufenden Countdown ab |

> **ℹ️ Hinweis:** Nach dem Annehmen startet ein **5-Sekunden-Countdown**. Wer sich in dieser Zeit bewegt, bricht die Teleportation automatisch ab.

---

### 🎲 Random Teleport

| Befehl | Beschreibung |
|--------|-------------|
| `/tpr` | Teleportiert dich an einen zufälligen Ort in der Oberwelt |

- Radius: **±100.000 Blöcke** vom Weltmittelpunkt
- Cooldown: **10 Minuten**
- Nur in der **Oberwelt** nutzbar
- Gefährliche Landeplätze (Wasser, Lava) werden automatisch abgelehnt

---

### 🗳️ Vote System

| Befehl | Beschreibung |
|--------|-------------|
| `/vote time <dawn\|day\|noon\|night>` | Startet eine Abstimmung zur Tageszeit |
| `/vote weather <clear\|rain\|thunder>` | Startet eine Abstimmung zum Wetter |
| `/vote accept` | Stimmt mit **JA** ab |
| `/vote decline` | Stimmt mit **NEIN** ab |
| `/vote cancel` | Bricht die aktive Abstimmung ab *(erfordert OP-Level 2)* |

**Vote-Regeln:**
- Eine Abstimmung läuft **60 Sekunden**
- **60 %** der Spieler müssen zustimmen
- Bei nur **einem** Spieler wird die Änderung sofort angewendet
- Der Starter votiert automatisch mit **JA**
- Nach einer erfolgreichen Abstimmung gilt ein **5-Minuten-Cooldown** pro Typ
- Der aktuelle Stand wird allen Spielern in der **Actionbar** angezeigt

---

## ⚙️ Installation

### Voraussetzungen

- **Minecraft** `1.21.1`
- **Fabric Loader** `>= 0.18.4`
- **Fabric API** (neueste Version für 1.21.1)
- **Java** `>= 21`

### Schritte

1. Lade die neueste `.jar`-Datei von der [Releases-Seite](../../releases) herunter.
2. Lege die Datei in den `mods/`-Ordner deines Fabric-Servers.
3. Starte den Server neu – fertig!

> **⚠️ Servermod:** Dieser Mod ist ausschließlich für den **Server** gedacht. Clients benötigen ihn **nicht** zu installieren.

---

## 🔨 Selbst Bauen

```bash
# Repository klonen
git clone https://github.com/dein-username/KiffHub-Essentials.git
cd KiffHub-Essentials

# Mod bauen
./gradlew build

# Die fertige .jar befindet sich in:
# build/libs/kiffhub-essentials-<version>.jar
```

**Anforderungen:**
- Java 21 JDK
- Internetverbindung (Gradle lädt Abhängigkeiten automatisch)

---

## 🗂️ Projektstruktur

```
src/
├── main/
│   ├── java/kiffhub/essentials/
│   │   ├── KiffHubEssentials.java      ← Mod-Einstiegspunkt
│   │   ├── TpaCommand.java             ← TPA + TPR Logik
│   │   ├── VoteCommand.java            ← Vote Logik
│   │   └── mixin/
│   │       └── ExampleMixin.java
│   └── resources/
│       ├── fabric.mod.json
│       └── assets/kiffhub-essentials/
│           └── icon.png
└── client/
    └── java/kiffhub/essentials/
        └── KiffHubEssentialsClient.java
```

---

## 🧩 Abhängigkeiten

| Abhängigkeit | Version |
|-------------|---------|
| [Fabric API](https://modrinth.com/mod/fabric-api) | `0.116.9+1.21.1` |
| Fabric Loader | `>= 0.18.4` |

---

## 📝 Changelog

### v1.0.0
- ✅ TPA-System mit `/tpa`, `/tph`, `/tpaccept`, `/tpdeny`, `/tpcancel`
- ✅ Random Teleport mit `/tpr` und Cooldown
- ✅ Vote-System für Zeit und Wetter mit Actionbar-Anzeige
- ✅ Automatische Timeout-Verwaltung für Anfragen und Countdowns

---

## 📄 Lizenz

Dieses Projekt steht unter der **CC0-1.0**-Lizenz – gemeinfrei, keine Einschränkungen.  
Siehe [LICENSE](LICENSE) für Details.

---

<div align="center">

Made with ☕ by **KiffKatze** • [kiffhub.de](https://kiffhub.de)

</div>