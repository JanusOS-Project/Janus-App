// SPDX-License-Identifier: GPL-3.0-only
/*
 * Copyright (c) 2026 Troy Mitchell <me@troy-y.org>
 *
 * Where Kotlin comes in: `phone` is what Host.kt has put there, and the library gets a host made of it.
 */
import { webCrypto } from './crypto.js';
import { main, read } from '../webota/lib/host.js';
import { plain } from '../webota/lib/reasons.js';
import { watchByKey } from '../webota/lib/watches.js';

const { phone } = globalThis;

const host = {
  now: () => phone.now(),
  timer: (id, ms) => phone.timer(id, ms),
  clear: (id) => phone.clear(id),
  next: () => phone.next(),
  send: (bytes) => phone.send(bytes),
  disconnect: () => phone.disconnect(),
  reconnect: (program) => phone.reconnect(program),
  inflate: (bytes) => phone.inflate(bytes),
  say: (event) => phone.say(event),
  crypto: webCrypto(phone),
};

// What the file is, or what is wrong with it, said in one event. The model by its name: a new one, which the library
// does not know, as the package has it
export async function describe() {
  try {
    const file = await read(host, phone.file());
    host.say({ t: 'file', ...file, model: watchByKey(file.model)?.name ?? file.model });
  } catch (e) {
    host.say({ t: 'bad', reason: plain(e).reason });
  }
}

/*
 * The file on its way into the watch's RAM, until the host's last event. That it is made for this watch the user has
 * said before (agreed): the library may know neither, and asks nobody.
 *
 * It is not told which watches there are releases for (released in webota/lib/rules.js). That decides only whether a
 * boot manager may be installed on a watch that could have one of its own, and nothing is installed here. So a program
 * goes into the RAM of any watch, whether the app has ever seen the list or not
 */
export function load() {
  const kept = phone.key();
  const key = kept && { key: { id: kept.id }, seconds: kept.seconds };
  return main(host, phone.file(), { action: 'load-ram', agreed: true, key });
}
