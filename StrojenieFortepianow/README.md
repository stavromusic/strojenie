# Strojenie fortepianów

Aplikacja Android do strojenia fortepianów. Interfejs po polsku, ciemny.

> **Uwaga:** kod powstał bez możliwości skompilowania go i uruchomienia przez autora. Algorytmy
> zostały sprawdzone tylko na sygnałach syntetycznych (w Pythonie). Jeśli budowanie się nie powiedzie
> albo coś zachowa się dziwnie, skopiuj komunikat lub opisz problem – da się to poprawić.

## Jak jest zbudowana
Po uruchomieniu od razu widać **główne okno strojenia** (bez przycisku START – aplikacja sama słucha
i rozpoznaje zagrany dźwięk):
- duża nazwa nuty, częstotliwość, odchylenie w centach i odchylenie względem stroju równomiernego (A=440),
- **stroboskop** (paski przesuwają się w prawo, gdy dźwięk za wysoki, w lewo, gdy za niski; stoją, gdy jest w stroju),
- **skala centów** (nieliniowa – dokładniejsza przy zerze) i **widmo** wokół strojonego alikwotu,
- **klawiatura** na dole: dotknięcie klawisza blokuje strojony dźwięk, „Auto” wraca do rozpoznawania.

Ikony u góry otwierają zakładki:
1. **Nieharmoniczność** – klawiatura zielenieje przy każdym zmierzonym klawiszu; wykresy B i krzywej strojenia.
2. **Krzywa** – wykres rozciągnięcia, ręczna korekta wybranego klawisza.
3. **Oktawy** – wykres zgrania oktaw (2:1, 4:2, 6:3, 8:4) i wybór typu dla każdego z czterech rejestrów.
4. **Podn. stroju** – pomiar odchyłek, przejście zgrubne z nadmiarem, strojenie dokładne.
5. **Ton wzorc.** – dźwięk wzorcowy wybranego klawisza.
6. **Temperacja** – A4 (435–445 Hz) i temperacje: równomierna, Werckmeister III, Vallotti, średniotonowa 1/4.
7. **Zakończ** (ikona ✓) – zapis wizyty. **Menu (⋮)** – klient i instrument, karta strojenia PDF
   (udostępnij lub zapisz na telefonie), nowa sesja.

Instrument i klienta dodajesz dopiero z menu; do tego czasu pomiary zapisują się jako sesja robocza
(nie giną po zamknięciu aplikacji).

## Budowa pliku APK bez Android Studio (GitHub Actions)
1. Rozpakuj ten plik ZIP.
2. W swoim repozytorium na github.com: **Add file → Upload files**, przeciągnij zawartość folderu
   (foldery `app`, `gradle` i pliki w głównym katalogu). Pliki o tych samych nazwach zostaną zastąpione.
3. **Commit changes**. Budowanie uruchomi się samo (zakładka **Actions**; potrwa kilka minut).
4. Po zielonym znaczku otwórz uruchomienie i pobierz plik z sekcji **Artifacts** (`strojenie-fortepianow-apk`).
5. Z archiwum wyjmij `app-debug.apk`, skopiuj na telefon i zainstaluj (zezwól na instalację z nieznanych źródeł).

Jeśli budowanie się nie uda: w uruchomieniu kliknij krok „Zbuduj wersję debug” i skopiuj komunikat błędu.

Wariant z Android Studio: File → Open → folder projektu → Run ▶ (lub Build → Build APK(s)).

## Pierwsza próba – co sprawdzić
1. Zagraj klawisz fortepianu (lub dźwięk bogaty w alikwoty). **Czysta sinusoida nie zadziała** –
   pomiar wymaga co najmniej trzech wyraźnych alikwotów.
2. Sprawdź, czy rozpoznana nuta jest właściwa, a odczyt w centach zgadza się z innym, sprawdzonym tunerem
   (kilka powtórzeń tego samego dźwięku).
3. Zagraj A4 i zobacz, jak daleko instrument jest od 440 Hz.
4. Zakładka **Nieharmoniczność**: graj pojedyncze struny (pozostałe wyciszone) – klawisze powinny zielenieć.
5. Sprawdź wykresy w zakładkach Krzywa i Oktawy.

## Znane ograniczenia
- Nie testowane na prawdziwym fortepianie ani na urządzeniu. Dokładność z symulacji to najlepszy przypadek.
- Automatyczne rozpoznawanie klawisza: w symulacji 99% poprawnych (rzadkie pomyłki oktawowe w górnym rejestrze).
  W razie wątpliwości dotknij klawisza, aby go zablokować.
- Domyślne parametry (nadmiar przy podniesieniu stroju, reguły zgrywania oktaw) to punkt wyjścia, nie recepta.
- Własne temperacje są w kodzie, bez ekranu.
- Brak kopii zapasowej bazy poza kartą PDF. Baza ma migrację ze starszej wersji (1 → 2): zrób kopię przed użyciem.
