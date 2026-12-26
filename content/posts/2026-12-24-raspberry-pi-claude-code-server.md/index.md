---
layout: layouts/post.html
title: "Turning an old Raspberry Pi into a Claude Code server, one prompt at a time"
date: 2026-12-24
modified: 2026-12-25
category: making-of
tags:
  - AI-Assisted Development
  - Claude Code
  - Raspberry Pi
  - Linux
  - tmux
  - Tailscale
  - GraalVM
comments: true
---

I was happy with my GitHub issue-driven development: write an issue, let Copilot work on it, review the pull request. I [told that story here](/posts/building-a-gift-card-management-app-with-github-copilot-my-first-completed-side-project/) last year. All of it worked from my phone, so my side projects moved forward during coffee breaks, or on weekends at the park, with one eye on the kids. I built plenty of projects that way.

<!-- more -->

Then GitHub stopped offering it to me for free. Around that time, I got to try Claude Code through [Sciam](https://www.sciam.fr), my employer. I no longer had my flow, but I could use that account to work on projects like [Vidocq](https://codefloe.com/Vidocq) or [diderot](https://github.com/sunix/diderot).

There was a catch: it kept me at my computer. After a day of client work, sitting down in front of the screen again for side projects was too much. It was wearing me out.

So I wanted my flow back: run Claude Code agents without having to turn on my computer, and reach them from anywhere. I had an old Raspberry Pi in a drawer. This is the journal of the day I put the two together, with ChatGPT guiding the installation and Claude Code taking over once it was running on the Pi: a formatted SD card, a native binary that refuses to start, and a web console I didn't have to build.

## Two Raspberry Pis, neither the right size

The plan had few parts: a Linux without a screen, SSH to get in, `tmux` so sessions survive a disconnection, Tailscale for access from outside, and Claude Code. The model runs in the cloud. The Pi only runs the CLI and its commands, which makes the idea less crazy than it sounds.

The first board was a Pi 3 Model B with 1 GB of RAM. ChatGPT advised against it and pointed me to a second-hand mini PC instead.

I had another one, with an odd, smaller HDMI connector. That one booted into Kodi, and I didn't know how to get out of it. It turned out to be a Pi 4 Model B, and for a minute it looked good: with 4 or 8 GB, we were done. Then I read its memory: 746 MB. It was the 1 GB model, with soldered RAM, so no upgrade possible.

![My two Raspberry Pis with their cases open, next to a game controller](/images/raspberry-claude-two-pis.jpg)
*The Pi 3 is on the right. The Pi 4 is at the bottom left, with its two small HDMI ports and a fan in the lid.*

Anthropic asks for 4 GB to run Claude Code. The reasonable answer was to stop there. I asked if we could try anyway.

## Preparing the SD card

Kodi had to go, replaced by a Linux with only the basics. Everything happens on the PC, before the Pi even boots:

1. Download [Raspberry Pi Imager](https://www.raspberrypi.com/software/) and install it.
2. Take the microSD card out of the Pi and plug it into the PC. Flashing erases it, so save anything you want to keep.
3. In Imager, choose the device: **Raspberry Pi 4**.
4. Choose the system: **Raspberry Pi OS Lite (64-bit)**. *Lite* means no desktop, which leaves the little memory there is to Claude Code. *64-bit* is required: Claude Code supports ARM64, not 32-bit ARM.
5. Choose the storage: the microSD card. Check its size, to be sure it isn't another disk.
6. In the settings, fill in what you need to get in without a screen or a keyboard: a hostname (`raspberry4-agent`), a username and password, the Wi-Fi if there is no Ethernet cable, and above all **enable SSH**.
7. Write the card.

Step 4 made me hesitate. At first I only saw *Raspberry Pi OS (Legacy, 64-bit) Lite*. Legacy is the previous Debian version. It would have worked, but the current one was there too, I just had to look further in the menus. The first list only offers versions with a desktop, so open **Raspberry Pi OS (other)** (my Imager is in French, but the system names are the same):

![Raspberry Pi Imager, with "Raspberry Pi OS (other)" selected in the list of systems](/images/raspberry-claude-imager-other.png)

*Raspberry Pi OS Lite (64-bit)* is the first one in the next list:

![Raspberry Pi Imager, with "Raspberry Pi OS Lite (64-bit)" selected](/images/raspberry-claude-imager-lite.png)

Imager also offers Raspberry Pi Connect, for remote access from a browser. ChatGPT suggested leaving it off, since SSH and Tailscale would cover that.

## Windows offered to format my SD card, and I said yes

The flashing ended with an error, Windows offered to format the card, and I accepted. Bad idea: Windows can't read Linux partitions, and the right answer to that question is always "Cancel". After unplugging and replugging it, the card was no longer detected.

It wasn't dead. Disk Management showed a "disk 2", RAW, 29.72 GB. That number matters, because `clean` erases the partition table of whichever disk you selected. So check the size first.

This is where to find it. If I remember correctly, I took this screenshot before the format, so the card still has its partitions, a small FAT32 one that Windows can read, and a large one for which it shows no file system:

![Windows Disk Management, with the 29.72 GB SD card shown as Disk 2](/images/raspberry-claude-disk-management.png)

Then, in a terminal:

```text
diskpart
list disk
select disk 2
clean
exit
```

I went through Imager again with the same choices, and this time it worked. I put the card back in the Pi, plugged in the power, and it answered over SSH:

```
$ uname -m
aarch64
$ free -h
               total        used        free      shared  buff/cache   available
Mem:           905Mi       168Mi       301Mi       3.9Mi       495Mi       737Mi
Swap:          904Mi          0B       904Mi
```

Two good surprises here. The same board now shows 905 MB instead of 746. And the `Swap` line isn't empty: we had planned a step to add some, but the system already creates its own, compressed in memory (`zram`).

## Claude Code fits in 905 MB

First, over SSH, I updated the system and installed a few tools, including `tmux`, which comes back later:

```bash
sudo apt update
sudo apt full-upgrade -y
sudo apt install -y git curl wget tmux htop jq build-essential ca-certificates
```

Claude Code itself installs with one command. It goes into `~/.local/bin`, so the second line adds that directory to the `PATH`:

```bash
curl -fsSL https://claude.ai/install.sh | bash
echo 'export PATH="$HOME/.local/bin:$PATH"' >> ~/.bashrc && source ~/.bashrc
```

Then check the installation, and start it:

```bash
claude --version
claude
```

On the first start, it asks for a theme, in a terminal on my PC connected to the Pi:

![First start of Claude Code on the Raspberry Pi, over SSH](/images/raspberry-claude-first-start.png)

Its first job was a hello world, to check that it could create files and run them on the Pi:

```
$ node index.js
Hello from Raspberry Pi!
```

Node.js wasn't installed, though. Claude tested the program with a temporary copy, then asked me before installing anything on the system:

![Claude Code explains that it tested the hello world with a temporary copy of Node.js](/images/raspberry-claude-hello-world.png)

Does the machine cope? Here is the same measurement a few hours later, with Claude Code at work. Compare the `Swap` line:

```
$ free -h
               total        used        free      shared  buff/cache   available
Mem:           905Mi       434Mi       333Mi       120Ki       196Mi       471Mi
Swap:          904Mi       382Mi       522Mi
```

Swap went from 0 to 382 MB. One session fits, far below the recommended 4 GB. I haven't tried running several.

## One click to get back to Claude

The real goal was to be able to turn off my PC. I started Claude in a `tmux` session, detached with `Ctrl+B` then `D`, and `tmux attach -t claude` brought me back to the exact same place.

Then I made it a Windows Terminal profile, with an SSH key instead of the password. The whole profile is this line:

```bash
ssh -t sunix@raspberry4-agent tmux new -As claude
```

`-A` attaches to the `claude` session if it exists, and creates it otherwise. The same shortcut works on the first day and on all the others.

## The install succeeded, the program never started

Next came Tailscale, but I wanted to try something first: [diderot](https://github.com/sunix/diderot), my package manager for AI agent skills ([part 1](https://blog.sunix.org/posts/building-diderot-a-package-manager-for-ai-agent-skills-one-prompt-at-a-time-part-1/) of its own making-of is on this blog). I couldn't remember whether I had published an ARM64 binary. I had. The installer picked it, verified its checksum, and copied it to `~/.local/bin`. Then:

```
$ diderot --version
The current machine does not support all of the following CPU features that are required by the image: [FP, ASIMD, CRC32, LSE].
Please rebuild the executable with an appropriate setting of the -march option.
```

The confirmation is in the CPU's feature list. Look for `atomics`, the name Linux gives to LSE:

```
$ grep -m1 Features /proc/cpuinfo
Features	: fp asimd evtstrm crc32 cpuid
```

It isn't there. LSE is a set of atomic instructions that arrived with ARMv8.1, and the Pi 4 stops at ARMv8.0. So `aarch64` is not one processor but a family, and my binary targeted a more recent member than the one I have. My release workflow does run `--version` on each binary, but on machines whose CPU has LSE. It could not catch this.

Claude offered to prepare a patch. I asked for an issue instead, and the detour paid off. Its first suggestion was to add the build option to `pom.xml`. While checking the configuration to write the issue, it found that the property was already set in `application.properties`, and corrected itself. The proposed fix is one more option at the end of an existing list:

```properties
quarkus.native.additional-build-args=<existing args>,-march=compatibility
```

It is now [diderot#108](https://github.com/sunix/diderot/issues/108). The fix hasn't been built or tested yet.

## The agent has its own GitHub account

To publish that issue, the Pi needed `gh`. I was about to authorize my personal account when I stopped: an agent running permanently on a small machine doesn't need access to all my repositories. And I don't necessarily want it to be able to merge.

I expected tokens and permissions to manage repository by repository. It's simpler than that: a separate account logs in like any other, and you invite it only where it is useful. Merging is then a matter of branch protection on `main`, because write access alone doesn't prevent it.

The account got its own SSH key, and the first try failed:

```
$ ssh -T git@github.com
git@github.com: Permission denied (publickey).
```

The key was registered on GitHub, but I had named it `id_ed25519_github`, and by default SSH only tries standard names. It has to be told, in `~/.ssh/config`:

```text
Host github.com
    HostName github.com
    User git
    IdentityFile ~/.ssh/id_ed25519_github
    IdentitiesOnly yes
```

Same command, right after:

```
$ ssh -T git@github.com
Hi sunixaishare-cloud! You've successfully authenticated, but GitHub does not provide shell access.
```

The issue was the first thing this account published. You can tell at a glance that the agent wrote it, which is the point.

## Same program, on a JVM

While waiting for a fixed binary, diderot also ships as a jar. With Java, adapting to the processor is the JVM's job. [JBang](https://www.jbang.dev/) installs the jar as a regular command and downloads the JDK it needs:

```
$ jbang trust add https://github.com/sunix/diderot/releases/latest/download/
$ jbang app install diderot@sunix
[jbang] Command installed: diderot

$ diderot --version
diderot 0.10.0
running from a jar
```

The `trust` line is there because JBang refuses to run code from an unknown URL without approval. It suggests a few settings, including `*`, which disables the protection entirely. Trusting only the releases of one project is enough.

The price is the startup: 6 to 7 seconds for each command on this Pi. That is my best reason to want the native binary fixed.

## A journal I can turn into a blog post

I had a precise use for diderot here: installing my [making-of](https://github.com/sunix/ai-skills/tree/main/skills/documentation/making-of) skill in the project. It makes the agent keep a journal of the work, with the decisions, the dead ends, and the real command outputs. I wanted that journal so I would have content I could easily convert into a blog post.

```
$ diderot status
STATE  SKILL      DECLARED  LOCKED                                         INSTALLED  PATH
ok     making-of  latest    ghcr.io/sunix/skills/making-of:latest (1.7.0)  1.7.0      .claude/skills/making-of
```

You are reading the result. Claude wrote the journal in French as we went along, including the part that happened in ChatGPT before it was installed, from the conversation I gave it. Then it adapted it into this post and opened the pull request on my blog, with its own GitHub account.

## The phone on 4G, with Claude at the other end

Back to Tailscale, which connects my machines through a private network without opening a port on my router. After `sudo tailscale up`, it said `Success`. That means the Pi joined my network, not that I can reach it:

```
$ tailscale status
100.x.x.x  raspberry4-agent  sunix@  linux  -
```

One line: the Pi was alone on its private network. I installed Tailscale on my phone, turned off the Wi-Fi, and opened an SSH connection over 4G. My session was there. On the Pi's side:

```
$ journalctl -u ssh
21:42:53 raspberry4-agent sshd-session[3789]: Accepted password for sunix from 100.x.x.x port 48832 ssh2
```

The Tailscale app on my phone now shows both machines (I masked the addresses):

![The Tailscale app on the phone, connected, listing the phone and raspberry4-agent](/images/raspberry-claude-tailscale-phone.png)

One trap to know about: by default, a machine's authorization expires. Mine would have dropped off the network six months later, possibly while I was away from home. For a server, disable key expiry in the Tailscale console.

## I was about to build a web console, it already existed

SSH from a phone works, but typing in a terminal with your thumbs isn't pleasant. I wanted a small web console: a chat to drive Claude and, if possible, access to the terminal.

I asked Claude for ideas, and its answer was to build nothing. Claude Code can already open the current session in the mobile app:

```text
/remote-control raspberry
```

A minute later I was writing to the same session from the app on my phone, with the whole history. This path goes through Anthropic's servers rather than Tailscale, and the Pi opens no port. The two complement each other: the app to talk to Claude, SSH and `tmux` when I need a real terminal.

## What happens if the Pi reboots?

The next morning, I asked Claude a simple question from my phone: if I restart the Pi, my `tmux` session disappears, doesn't it? It does, and Claude stops with it. The conversation is saved on the SD card, but Remote Control needs a running Claude on the Pi. After a power cut, the app would have nothing to talk to until I logged in over SSH and started it again.

So Claude has to start with the machine. There is a mode made for this. `claude --remote-control` opens one conversation, while `claude remote-control`, without the dashes, runs a server that waits for me and lets me open new conversations from the app.

That raised another question: in which directory? I had started everything in a hello world project, which is not where I want an agent to live. We chose the parent, `~/projects`, where each repository has its own folder. A `CLAUDE.md` file there gives every new conversation the rules of the house: work from a fork, never merge, keep my email address private, no heavy builds on this machine.

The rest is a small systemd service, in `~/.config/systemd/user/claude-remote.service`. Look at the `ExecStart` line, where `--capacity 2` limits the server to two conversations at a time, because of the memory:

```ini
[Unit]
Description=Claude Code Remote Control server
StartLimitIntervalSec=600
StartLimitBurst=10

[Service]
WorkingDirectory=%h/projects
Environment=PATH=%h/.local/bin:%h/.jbang/bin:/usr/local/bin:/usr/bin:/bin
ExecStart=%h/.local/bin/claude remote-control --name raspberry-projects --capacity 2
Restart=always
RestartSec=30

[Install]
WantedBy=default.target
```

Two commands enable it. The second one matters on a server: without it, my user's services wait for me to log in.

```bash
systemctl --user enable claude-remote
loginctl enable-linger
```

The first start failed, and running the command by hand showed why:

```
Error: Workspace not trusted. Please run `claude` in /home/sunix/projects first to review and accept the workspace trust dialog.
```

Claude Code wants a human to approve a directory before working in it. It has to be done once, in a terminal: run `claude` in `~/projects`, accept, and quit. Claude wrote the service, but left that approval to me.

That left the real test. I rebooted the Pi, did not log in over SSH, and wrote from the app: "are you there?" Claude answered. I asked it to check that it really was on my Raspberry Pi. In what it found, look at the uptime and the number of users:

```console
$ uptime
 22:52:11 up 19 min,  0 users,  load average: 0.05, 0.01, 0.00
$ systemctl --user is-active claude-remote
active
```

The machine had been up for 19 minutes, nobody had logged in, and the service was running. The old conversation did not come back by itself, since the server opens new ones. But it was still on the SD card, so I asked the new Claude to read it and pick up the work. This paragraph is the result.

Here is the app on my phone, in French. The Pi is listed as a device, with this conversation, "Blogging from Claude on a Raspberry Pi 4", just below. "Sessions max" means that the limit of two conversations is reached:

![The Claude app on the phone, with raspberry4-agent as a device and its recent sessions](/images/raspberry-claude-app-sessions.png)

## What I get that I didn't have before

Since then, I have been talking to Claude from my phone. So what is the difference with the usual ways of using Claude Code?

**Compared with starting a session from the phone app.** By default, such a session runs on a machine managed by Anthropic, which can be reclaimed when it is idle. That is convenient, and there is nothing to maintain. Here, the machine is mine:

- it is a real Linux where I install the tools I want, and they are still there the next day;
- the agent has its own GitHub account, so what it does is signed with its name and limited to what I gave it;
- I can give it more over time. The next idea is its own mailbox. Its own, not mine: an agent that reads emails also reads what strangers write to it.

**Compared with Claude Code on my PC.** A Pi uses far less power than a PC left on all day, and I don't have to sit in front of a screen. I send a message, put the phone away, and come back to the answer later.

The price is the hardware: two conversations at a time at most, no heavy builds, and a machine to keep up to date myself.

But the idea holds, on a Pi with less than a quarter of the recommended memory: the agent runs without my PC, and I can reach it from my phone.
