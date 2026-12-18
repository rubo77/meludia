#!/usr/bin/env node

const { spawnSync } = require('child_process');
const path = require('path');

const task = process.argv[2] || 'assembleDebug';
const androidDir = path.join(__dirname, '..', 'android');
const command = process.platform === 'win32' ? 'gradlew.bat' : './gradlew';

const result = spawnSync(command, [task], {
  cwd: androidDir,
  stdio: 'inherit',
  shell: process.platform === 'win32',
});

if (result.error) {
  console.error(result.error.message);
  process.exit(1);
}

process.exit(result.status ?? 1);
