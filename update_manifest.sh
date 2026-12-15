#!/bin/bash
sed -i '/<uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" \/>/a \    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" \/>\n    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE" \/>' app/src/main/AndroidManifest.xml
sed -i '/<activity/i \        <service\n            android:name=".WifiForegroundService"\n            android:exported="false"\n            android:foregroundServiceType="connectedDevice"\n            \/>' app/src/main/AndroidManifest.xml
