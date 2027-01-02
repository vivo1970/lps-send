# Compiles and runs the platform-independent logic checks of Live Photo Show Send on the host JVM:
# Config, SendLoop, Subnet, FtpClient, connection QR codes (no Android classes, no Gradle; the FTP checks use the loopback address 127.0.0.1 only). Needs the Kotlin 2.3.10
# compiler artifacts already present in the Gradle cache (they are after one successful Gradle build).
# Uses JAVA_HOME (JDK 17) and GRADLE_USER_HOME (default: %USERPROFILE%\.gradle), or the parameters below.
param(
    [string]$JavaHome = $env:JAVA_HOME,
    [string]$GradleUserHome = $(if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { Join-Path $env:USERPROFILE '.gradle' })
)
$ErrorActionPreference = 'Stop'
if (!$JavaHome) { throw 'Set JAVA_HOME to a JDK 17 or pass -JavaHome.' }
$java = Join-Path $JavaHome 'bin\java.exe'
$cache = Join-Path $GradleUserHome 'caches\modules-2\files-2.1'
function CachedJar($group, $name, $version) {
    $jar = Get-ChildItem "$cache\$group\$name\$version" -Recurse -File -Filter "$name-$version.jar" |
        Select-Object -First 1 -ExpandProperty FullName
    if (!$jar) { throw "Required artifact is not cached: $name $version" }
    $jar
}
$stdlib = CachedJar 'org.jetbrains.kotlin' 'kotlin-stdlib' '2.3.10'
$compiler = @(
    (CachedJar 'org.jetbrains.kotlin' 'kotlin-compiler-embeddable' '2.3.10')
    $stdlib
    (CachedJar 'org.jetbrains.kotlin' 'kotlin-script-runtime' '2.3.10')
    (CachedJar 'org.jetbrains.kotlin' 'kotlin-reflect' '1.6.10')
    (CachedJar 'org.jetbrains.kotlin' 'kotlin-daemon-embeddable' '2.3.10')
    (CachedJar 'org.jetbrains.kotlinx' 'kotlinx-coroutines-core-jvm' '1.8.0')
    (CachedJar 'org.jetbrains' 'annotations' '13.0')
) -join ';'
$root = Split-Path $PSScriptRoot -Parent
$out = Join-Path ([System.IO.Path]::GetTempPath()) ("lps-send-host-" + [guid]::NewGuid())
New-Item -Path $out -ItemType Directory | Out-Null
try {
    $ErrorActionPreference = 'Continue' # compiler warnings go to stderr; failures are detected by exit code
    $main = "$root\app\src\main\kotlin\local\lpssend"
    $test = "$root\app\src\test\kotlin\local\lpssend\LogicChecks.kt"
    & $java -cp $compiler org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 `
        -classpath $stdlib -d $out "$main\Ini.kt" "$main\Config.kt" "$main\Json.kt" "$main\Schema.kt" "$main\SettingsApi.kt" "$main\SettingsHttp.kt" "$main\Discovery.kt" "$main\SendLoop.kt" "$main\FtpClient.kt" "$main\Connect.kt" "$main\SettingsCopy.kt" "$main\WebViewCheck.kt" $test
    if ($LASTEXITCODE -ne 0) { throw 'Host checks compilation failed' }
    & $java -cp "$out;$stdlib" local.lpssend.LogicChecksKt $root
    if ($LASTEXITCODE -ne 0) { throw 'Host checks failed' }
} finally {
    Remove-Item $out -Recurse -Force -ErrorAction SilentlyContinue
}
