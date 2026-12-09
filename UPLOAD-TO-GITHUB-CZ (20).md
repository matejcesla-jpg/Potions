# Jak dostat MinePhone 0.3.2 do GitHub Actions

Přímý zápis do repozitáře přes toto GitHub připojení je odmítnut chybou 403, proto musíš udělat jediný commit ručně přes web GitHubu.

1. Rozbal `MinePhone-0.3.2-GitHub-Source.zip` na počítači.
2. Otevři https://github.com/matejcesla-jpg/Potions
3. Zvol **Add file → Upload files**.
4. Přetáhni obsah rozbalené složky (ne nadřazenou složku jako celek) do repozitáře. Zachovej strukturu `src/`, `build.gradle`, `settings.gradle`, `gradle.properties` a `.github/workflows/main.yml`.
5. Potvrď **Commit changes** do `main`.
6. Otevři záložku **Actions**, počkej na workflow **Build MinePhone** a otevři dokončený běh.
7. V části **Artifacts** stáhni `MinePhone-0.3.2`. Uvnitř bude instalovatelný `minephone-0.3.2.jar`.

Před nahráním může GitHub nabídnout přepsání existujících souborů. Přepisuje se pouze projekt MinePhone; neodstraňuj jiné nesouvisející soubory v repozitáři.
