@echo off
chcp 65001 >nul
cd /d "%~dp0"
rem Kontrakt limiti ("Sotuvchilar guruhi limitlari") testi, taxminan 20 daqiqa.
rem Qo'shimcha sozlamalar: run-kontrakt-limit.bat -Dkl.limit=10 -Dkl.product=Винфос -Dkl.qoldir=true
echo Kontrakt limiti testi ishga tushyapti (taxminan 20 daqiqa)...
echo Klaviatura va sichqonchaga tegmang: E-IMZO paroli avtomatik kiritiladi.
call mvn test -Dsuite=kontrakt-limit.xml %*
echo.
echo Hisobot: target\surefire-reports\index.html
echo Xato rasmlari (bo'lsa): target\xato-rasmlar, target\reg-dump
start "" "target\surefire-reports\index.html"
pause
