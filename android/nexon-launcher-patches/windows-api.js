'use strict';
const fs = require('fs');
const os = require('os');
const path = require('path');
const { execFile } = require('child_process');
const { shell } = require('electron');

const AMD64 = process.arch === 'x64';
const REG_PATH = 'HKCU\\SOFTWARE\\Nexon Launcher';
const storeFile = path.join(os.homedir(), '.config', 'nexon_registry_shim.json');
const KEY_QUERY_VALUE = 0x0001;
const KEY_SET_VALUE = 0x0002;
const KEY_WOW64_64KEY = 0x0100;
const HKEY_CURRENT_USER = 0x80000001;
const HKEY_LOCAL_MACHINE = 0x80000002;
const ERROR_SUCCESS = 0;
const REG_SZ = 1;
const REGKEY_MAP = { HKCU: HKEY_CURRENT_USER, HKLM: HKEY_LOCAL_MACHINE };

function readStore() {
    try { return JSON.parse(fs.readFileSync(storeFile, 'utf-8')); } catch (e) { return {}; }
}
function writeStore(data) {
    try { fs.mkdirSync(path.dirname(storeFile), { recursive: true }); fs.writeFileSync(storeFile, JSON.stringify(data)); } catch (e) {}
}
function regFullPath(hkey, subkey, name) {
    const root = hkey === HKEY_CURRENT_USER ? 'HKCU' : (hkey === HKEY_LOCAL_MACHINE ? 'HKLM' : String(hkey));
    return root + '\\' + subkey + (name ? '\\' + name : '');
}
const regutil = {
    split_regkey(key) {
        const raw = key.split('\\');
        return [REGKEY_MAP[raw[0]], raw.slice(1).join('\\')];
    },
    getString(key, subkey, name, wow64 = false) {
        return new Promise((resolve, reject) => {
            if (subkey.toLowerCase() === 'software\\microsoft\\cryptography' && name === 'MachineGuid') {
                const store = readStore();
                if (!store._machineGuid) {
                    store._machineGuid = '00000000-0000-4000-8000-' + String(Date.now()).padStart(12, '0').slice(-12);
                    writeStore(store);
                }
                return resolve(store._machineGuid);
            }
            const store = readStore();
            const full = regFullPath(key, subkey, name);
            if (Object.prototype.hasOwnProperty.call(store, full)) return resolve(store[full]);
            reject();
        });
    },
    setString(key, subkey, name, value, wow64 = false) {
        return new Promise((resolve) => {
            const store = readStore();
            store[regFullPath(key, subkey, name)] = String(value);
            writeStore(store);
            resolve();
        });
    },
};
function getReg(name, defaultValue = null) {
    return new Promise((resolve) => {
        const full = REG_PATH + '\\' + name;
        const store = readStore();
        if (Object.prototype.hasOwnProperty.call(store, full)) resolve(store[full]);
        else resolve(defaultValue);
    });
}
function setReg(name, value) {
    return new Promise((resolve) => {
        const store = readStore();
        store[REG_PATH + '\\' + name] = String(value);
        writeStore(store);
        resolve(true);
    });
}
function isEventOpened(name) { return false; }
function getFreeSpace(folder) { return 10 * 1024 * 1024 * 1024; }
function shellExecute(file, params, operation, cwd) {
    return new Promise((resolve, reject) => {
        try {
            if (/^https?:/i.test(file)) {
                shell.openExternal(file).then(resolve, reject);
                return;
            }
            let cmd = file, args = [];
            if (params) args = Array.isArray(params) ? params : String(params).split(/\s+/).filter(Boolean);
            const child = require('child_process').spawn(cmd, args, { cwd: cwd || undefined, detached: true, stdio: 'ignore' });
            child.unref();
            resolve();
        } catch (e) { reject(e); }
    });
}
function loadLibrary(p) { return 0; }
function freeLibrary(h) { return 0; }
function getProcAddressByOrdinal(h, ordinal) { return 0; }
function getThisModulePath() { return process.execPath; }
function getOsVersion() { return { major: 10, minor: 0, buildNumber: 19045 }; }
function isWindows10OrGreater() { return true; }
module.exports = { isEventOpened, getFreeSpace, shellExecute, getReg, setReg, regutil, loadLibrary, freeLibrary, getProcAddressByOrdinal, getThisModulePath, isWindows10OrGreater, AMD64, getOsVersion };
