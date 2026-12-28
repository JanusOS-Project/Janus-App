// SPDX-License-Identifier: GPL-3.0-only
/*
 * Copyright (c) 2026 Troy Mitchell <me@troy-y.org>
 *
 * The part of Web Crypto that the library calls (docs/library.md of janus-webota), done by the phone. A key is a
 * number here: what it stands for stays in Kotlin (Vault.kt).
 */
const key = (id) => ({ id });
const bytes = (b) => (b instanceof ArrayBuffer ? new Uint8Array(b) : b);
// Web Crypto answers with an ArrayBuffer, which has nothing around the bytes that are meant
const buffer = (b) => (b.length === b.buffer.byteLength ? b.buffer : b.slice().buffer);

export function webCrypto(vault) {
  return {
    getRandomValues(array) {
      array.set(vault.random(array.length));
      return array;
    },
    subtle: {
      digest: async (_, data) => buffer(vault.sha256(bytes(data))),
      async generateKey() {
        const id = vault.newPair();
        return { privateKey: key(id), publicKey: key(id) };
      },
      exportKey: async (_, k) => buffer(vault.publicOf(k.id)),
      async importKey(_, data, algorithm) {
        const isPoint = (algorithm.name ?? algorithm) === 'ECDH';
        return key(isPoint ? vault.importPublic(bytes(data)) : vault.importSecret(bytes(data)));
      },
      deriveBits: async ({ public: theirs }, mine) => buffer(vault.agree(mine.id, theirs.id)),
      deriveKey: async ({ salt, info }, k) => key(vault.derive(k.id, bytes(salt), bytes(info))),
      sign: async (_, k, data) => buffer(vault.sign(k.id, bytes(data))),
      encrypt: async ({ iv }, k, data) => buffer(vault.seal(k.id, bytes(iv), bytes(data))),
      decrypt: async ({ iv }, k, data) => buffer(vault.open(k.id, bytes(iv), bytes(data))),
    },
  };
}
