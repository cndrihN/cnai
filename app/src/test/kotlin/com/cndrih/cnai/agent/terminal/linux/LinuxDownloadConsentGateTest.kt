package com.cndrih.cnai.agent.terminal.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinuxDownloadConsentGateTest {
    @Test
    fun detectsPackageManagersAndArtifactDownloads() {
        listOf(
            "apt update",
            "sudo apt-get -y install php8.4-cli",
            "cn-apt install composer",
            "apk add --no-cache php",
            "set -e\napt-get install -y cmake",
            "npm ci",
            "yarn install",
            "composer require laravel/framework",
            "python3 -m pip install requests",
            "uv tool install ruff",
            "curl -fL https://example.invalid/tool.tar.gz -o tool.tar.gz",
            "sudo wget https://example.invalid/file.zip",
            "git clone https://github.com/org/repo.git",
            "bash -c 'apt-get update && apt-get install -y cmake'",
            "busybox wget https://example.invalid/tool.tar.gz",
            "./gradlew assembleDebug",
            "go build ./...",
            "cargo build",
            "bundle install",
            "sdkmanager \"platform-tools\"",
            "gh release download v1.0",
            "python3 -c 'import urllib.request; urllib.request.urlretrieve(url, file)'",
        ).forEach { command ->
            assertTrue("Not detected: " + command, LinuxDownloadConsentGate.requiresDownload(command))
        }
    }

    @Test
    fun doesNotGateOrdinaryReadOnlyCommands() {
        listOf(
            "php -v",
            "composer --version",
            "node --version",
            "npm --version",
            "yarn --version",
            "apache2ctl -t",
            "mysqld --version",
            "mysql --version",
            "ffmpeg -version",
            "cmake --version",
            "jadx --version",
            "command -v php8.4",
            "apt-cache policy php8.4-cli",
            "which curl",
            "command -v gradle",
            "gradle --version",
            "yarn --version",
        ).forEach { command ->
            assertFalse("Incorrectly detected: " + command, LinuxDownloadConsentGate.requiresDownload(command))
        }
    }

    @Test
    fun approvalParserRequiresAffirmativeAndDistinguishesDeclines() {
        assertEquals(LinuxDownloadConsentGate.UserDecision.APPROVE, LinuxDownloadConsentGate.userDecision("yes, go ahead"))
        assertEquals(LinuxDownloadConsentGate.UserDecision.APPROVE, LinuxDownloadConsentGate.userDecision("I accept"))
        assertEquals(LinuxDownloadConsentGate.UserDecision.APPROVE, LinuxDownloadConsentGate.userDecision("please proceed"))
        assertEquals(LinuxDownloadConsentGate.UserDecision.DECLINE, LinuxDownloadConsentGate.userDecision("no, don't install it"))
        assertEquals(LinuxDownloadConsentGate.UserDecision.DECLINE, LinuxDownloadConsentGate.userDecision("cancel"))
        assertEquals(LinuxDownloadConsentGate.UserDecision.NONE, LinuxDownloadConsentGate.userDecision("What is this package for?"))
        assertEquals(LinuxDownloadConsentGate.UserDecision.NONE, LinuxDownloadConsentGate.userDecision("I do not know"))
    }
}
