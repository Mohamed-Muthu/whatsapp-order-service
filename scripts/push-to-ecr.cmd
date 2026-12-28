@echo off
rem ---------------------------------------------------------------------------
rem Milestone 16: build the app's Docker image and upload it to Amazon ECR.
rem
rem   Usage (from the order-service folder):   scripts\push-to-ecr.cmd v1
rem
rem   "v1" is the version name (the "tag"). Use a new one every time: v2, v3...
rem   The region is Mumbai (ap-south-1) unless you set AWS_REGION first, e.g.
rem   set AWS_REGION=eu-west-1
rem
rem Needs: Docker Desktop running, AWS CLI v2, a logged-in profile, and in
rem this window:  set AWS_PROFILE=shop
rem ---------------------------------------------------------------------------
setlocal

set TAG=%~1
if "%TAG%"=="" (
  echo Please give a version, for example:  scripts\push-to-ecr.cmd v1
  exit /b 1
)
rem Safety: this computer may also have keys for another AWS account (the
rem "default" profile). Only go on when a profile was chosen on purpose.
if "%AWS_PROFILE%"=="" (
  echo STOPPED: no AWS profile chosen in this window, so nothing was done.
  echo Run this first, in this same window, then try again:
  echo    set AWS_PROFILE=shop
  exit /b 1
)
if "%AWS_REGION%"=="" set AWS_REGION=ap-south-1
set REPO=order-service

rem 1. Which AWS account are we logged in to?
set ACCOUNT=
for /f %%i in ('aws sts get-caller-identity --query Account --output text') do set ACCOUNT=%%i
if "%ACCOUNT%"=="" (
  echo Could not reach AWS. Run "aws login --profile %AWS_PROFILE%" first, then try again.
  exit /b 1
)
set REGISTRY=%ACCOUNT%.dkr.ecr.%AWS_REGION%.amazonaws.com
echo.
echo    AWS profile: %AWS_PROFILE%
echo    AWS account: %ACCOUNT%
echo    Region:      %AWS_REGION%
set ANSWER=
set /p ANSWER=Is this your NEW shop account? Type yes to go on: 
if /i not "%ANSWER%"=="yes" (
  echo Nothing was changed.
  exit /b 1
)

rem 2. Create the repository the first time only (a rerun finds it and goes on).
rem    IMMUTABLE: a version, once uploaded, can never be replaced.
rem    scanOnPush: AWS checks every image for known security problems.
aws ecr describe-repositories --repository-names %REPO% --region %AWS_REGION% >nul 2>&1
if errorlevel 1 (
  echo Creating ECR repository %REPO% ...
  aws ecr create-repository --repository-name %REPO% --region %AWS_REGION% --image-tag-mutability IMMUTABLE --image-scanning-configuration scanOnPush=true >nul || exit /b 1
) else (
  echo ECR repository %REPO% is already there.
)
rem Keep only the newest 10 images, so old ones don't cost storage forever.
rem (Every time: safe to repeat, and fixes a run that stopped right after creating.)
aws ecr put-lifecycle-policy --repository-name %REPO% --region %AWS_REGION% --lifecycle-policy-text file://scripts/ecr-lifecycle-policy.json >nul || exit /b 1

rem 3. Build for linux/amd64, the processor type our AWS servers use, even if
rem    this computer is different. Uses your normal Docker settings.
docker build --platform linux/amd64 -t %REPO%:%TAG% . || exit /b 1
docker tag %REPO%:%TAG% %REGISTRY%/%REPO%:%TAG% || exit /b 1

rem 4. Log in to ECR and upload, with a TEMPORARY Docker settings folder.
rem    Why: ECR's login password is very long. Docker Desktop normally keeps
rem    logins in the Windows password store (Credential Manager), which refuses
rem    such long ones ("The stub received bad data"). In the temporary folder,
rem    Docker keeps the login in a file instead. That file is deleted at the end,
rem    also if something fails. The login is only valid for 12 hours anyway.
rem    Your normal Docker settings are not touched.
rem
rem    Which Docker engine the build used (e.g. Docker Desktop's "desktop-linux"),
rem    so the upload talks to the same one with the temporary settings:
set ENGINE=
for /f "usebackq delims=" %%h in (`docker context inspect --format "{{.Endpoints.docker.Host}}"`) do set ENGINE=%%h
set LOGINDIR=%TEMP%\order-ecr-login-%RANDOM%%RANDOM%
mkdir "%LOGINDIR%" || exit /b 1
rem An "auths" entry tells Docker to keep logins in this file (with no entry,
rem Docker would pick the Windows password store again by itself).
> "%LOGINDIR%\config.json" echo {"auths":{"%REGISTRY%":{}}}
call :upload
set RESULT=%ERRORLEVEL%
rmdir /s /q "%LOGINDIR%"
if not "%RESULT%"=="0" (
  echo.
  echo STOPPED: the upload failed ^(the reason is above^). The temporary login was deleted.
  echo It is safe to run the same command again.
  exit /b 1
)

echo.
echo Done. Your image is:  %REGISTRY%/%REPO%:%TAG%
echo See it with:  aws ecr describe-images --repository-name %REPO% --region %AWS_REGION%
endlocal
exit /b 0

:upload
setlocal
set DOCKER_CONFIG=%LOGINDIR%
if not defined DOCKER_HOST if defined ENGINE set DOCKER_HOST=%ENGINE%
echo Logging in to ECR (Docker may warn that the password is stored unencrypted:
echo that is the temporary file, deleted in a moment)...
aws ecr get-login-password --region %AWS_REGION% | docker login --username AWS --password-stdin %REGISTRY% || exit /b 1
docker push %REGISTRY%/%REPO%:%TAG% || exit /b 1
endlocal
exit /b 0
