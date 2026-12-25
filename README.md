# JoinShield

![JoinShield: keeps bots out and lets your players in](docs/cover.png)

[![Discord](https://img.shields.io/badge/Discord-Join%20us-5865F2?logo=discord&logoColor=white)](https://discord.gg/Yt55FpTN77)

A Paper plugin that protects Minecraft servers from bot joins and chat spam.

[Türkçe](#türkçe) · Paper 1.21.11 · Java 21 · Built with Claude

## What it does

- **Limits each address.** By default, 6 joins a minute and 4 players online at the same time.
- **Notices attacks.** When more than 15 new players try to join within 10 seconds, strict mode starts. It ends by itself after a quiet minute.
- **Keeps your players in.** Anyone who has played for 10 minutes is known and can join during an attack.
- **Slows bots down.** In strict mode, new players must join a second time after a few seconds, and only 3 get in every 10 seconds.
- **Removes the first bots.** New players who got in just before the attack was noticed must join again too.
- **Stops chat spam from new players.** It blocks fast messages and the same long message from several players.

## What it cannot do

JoinShield does not stop attacks that flood your internet connection. A plugin only sees traffic that has already reached the server. For those attacks, use a protection service made for Minecraft, and keep the real address of your server private.

It is a first version. It was tested on a local Paper server with up to 60 test players joining at once, not in a real attack.

## Install

1. Download the plugin from [Releases](https://github.com/dehahamzainc/joinshield/releases) and put it in the `plugins` folder.
2. Restart the server.
3. Change `plugins/JoinShield/config.yml` if you need to, then run `/joinshield reload`.

**Behind Velocity or BungeeCord:** set up player address forwarding first. Without it, all players seem to come from the proxy's address, and the limits would block real players.

## Command

`/joinshield [status|auto|on|off|reload]`

| Permission | Default | Use |
| --- | --- | --- |
| `joinshield.admin` | op | Use the command |
| `joinshield.alerts` | op | See when strict mode starts and ends |
| `joinshield.bypass` | op | Skip the chat check |

`on` keeps strict mode on. `off` turns strict mode off, but the address and chat limits stay on.

## Known players

On the first start, players who have been coming for more than a day are added to the known list. This is skipped when `online-mode` is off, because anyone can use any name there. On those servers, a known player must also join from the same address as before.

The plugin does not store addresses as they are. It saves a salted code in `known-players.txt`. Keep `salt.bin` private. The plugin sends no data anywhere.

## Build

```
gradle build
```

The plugin is written to `build/libs`. The protection logic is in `Guard.java`, which does not depend on Paper, and `GuardTest.java` tests it with a pretend clock.

## Community

News and help are on [Discord](https://discord.gg/Yt55FpTN77).

## Türkçe

JoinShield, Minecraft sunucularını bot girişlerinden ve sohbet spamından koruyan bir Paper eklentisidir.

- **Her adresi sınırlar.** Varsayılan olarak dakikada 6 giriş ve aynı anda 4 oyuncu.
- **Saldırıyı fark eder.** 10 saniyede 15'ten fazla yeni oyuncu girmeye çalışırsa sıkı mod açılır. Bir dakika sakin geçince kendiliğinden kapanır.
- **Oyuncularını dışarıda bırakmaz.** En az 10 dakika oynamış oyuncular tanınır ve saldırı sırasında da girebilir.
- **Botları yavaşlatır.** Sıkı modda yeni oyuncular birkaç saniye sonra ikinci kez girmelidir ve 10 saniyede en fazla 3 kişi alınır.
- **İlk giren botları çıkarır.** Saldırı fark edilmeden hemen önce giren yeni oyuncular da tekrar girmek zorundadır.
- **Yeni oyuncuların sohbet spamını keser.**

**Neyi yapamaz?** İnternet hattını trafiğe boğan saldırıları durduramaz. Bunun için Minecraft'a uygun bir koruma servisi kullan ve sunucunun gerçek adresini gizli tut.

**Kurulum:** Eklentiyi `plugins` klasörüne koy ve sunucuyu yeniden başlat. Mesajları Türkçe yapmak için `config.yml` içinde `language: tr` yaz ve `/joinshield reload` komutunu çalıştır. Velocity veya BungeeCord kullanıyorsan önce oyuncu adresi aktarımını ayarla.

Duyurular ve yardım için [Discord sunucumuza](https://discord.gg/Yt55FpTN77) gel.

## License

[MIT](LICENSE)
