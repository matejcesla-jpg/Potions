# MinePhone 0.3.3 – soubory pro nahrazení na GitHubu

Tento ZIP je připraven jako **overlay do kořene repozitáře** `matejcesla-jpg/Potions`.

## Co nahrazuje / přidává

- `src/client/java/dev/minephone/client/PhoneScreen.java` – nový vlastní iOS-like vzhled telefonu (nahrazuje starou obrazovku s šedými Minecraft tlačítky).
- `src/client/java/dev/minephone/client/MinePhoneClient.java` – inicializuje síťovou službu a otevírá nový telefon klávesou P.
- `src/client/java/dev/minephone/client/network/MinePhoneService.java` – klientská komunikace s MinePhone backendem.
- `src/main/resources/fabric.mod.json` – metadata modu s verzí z Gradle.
- `src/main/resources/assets/minephone/lang/en_us.json` – názvy klávesy a kategorie.
- `gradle.properties`, `build.gradle`, `settings.gradle` – Fabric/Minecraft 1.21.11 a verze 0.3.3.
- `.github/workflows/main.yml` – GitHub Actions build a artifact `MinePhone-0.3.3`.

## Postup

1. Udělej si zálohu současného repozitáře.
2. Rozbal ZIP na počítači.
3. Otevři GitHub repo `matejcesla-jpg/Potions`.
4. Zvol **Add file → Upload files**.
5. Přetáhni do uploadu **obsah rozbalené složky** (ne nadřazenou složku). Zachovej přesné cesty `src/...`, `.github/...`, `build.gradle` atd.
6. Potvrď commit do `main`.
7. Otevři GitHub Actions a vyber nejnovější workflow **Build MinePhone 0.3.3**.
8. Po úspěchu stáhni artifact **MinePhone-0.3.3**. Uvnitř bude `minephone-0.3.3.jar`.
9. V Minecraftu odstraň staré JARy MinePhone z `.minecraft/mods` a vlož nový JAR.

## Kontrola

Před instalací zkontroluj, že JAR obsahuje:
- `dev/minephone/client/PhoneScreen.class`
- `dev/minephone/client/network/MinePhoneService.class`
- `fabric.mod.json` s verzí `0.3.3`

Pokud Actions selže, neinstaluj starý artifact. Pošli log z kroku **Build MinePhone 0.3.3**.

## Poznámky k funkcím

UI obsahuje telefonní rámeček, status bar, Dynamic Island-like výřez, lokální čas, app ikony, dock, notifikační banner a čtyři nastavitelné barevné tapety. Accounts/contacts/messages jsou napojené na MinePhone backend. Hovory mají zatím signalizaci; skutečný zvuk/video transport v Minecraftu tento patch ještě nedodává.
