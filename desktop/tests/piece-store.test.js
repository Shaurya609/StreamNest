'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const { createHash } = require('crypto');
const { install } = require('../overlay/butter-provider/streamnest-piece-store');

function fixture() {
 const blocks = Array.from({ length: 64 }, (_, index) => Buffer.alloc(16384, index));
 const piece = { length: 1048576, _buffer: blocks, _buffered: 64, _chunks: 64 };
 const expected = Buffer.concat(blocks);
 const actual = Buffer.alloc(piece.length);
 let maxWrite = 0;
 let writes = 0;
 const entry = (from, to) => ({ from, to, offset: 23, file: {
  open(callback) {
   callback(null, { write(offset, buffer, done) {
    writes++;
    maxWrite = Math.max(maxWrite, buffer.length);
    buffer.copy(actual, from + offset - 23);
    setImmediate(done);
   } });
  }
 } });
 const raw = { length: piece.length, chunkMap: [[entry(0, 500003), entry(500003, piece.length)]] };
 const torrent = { store: { store: raw }, streamnestFileStore: raw };
 const budget = { pendingBytes: 0, peakPendingBytes: 0 };
 install(torrent, budget);
 return { torrent, budget, piece, expected, actual, maxWrite: () => maxWrite, writes: () => writes };
}

function verify(f) {
 return new Promise(resolve => {
  assert.equal(f.torrent.streamnestVerifyPiece(0, f.piece, (hash, write) => resolve({ hash, write })), true);
 });
}

test('fragmented pieces hash before bounded writes and preserve bytes across file boundaries', async () => {
 const f = fixture();
 const { hash, write } = await verify(f);
 assert.equal(hash, createHash('sha1').update(f.expected).digest('hex'));
 assert.equal(f.writes(), 0);
 await new Promise((resolve, reject) => write(error => error ? reject(error) : resolve()));
 assert.deepEqual(f.actual, f.expected);
 assert.equal(f.maxWrite(), 256 * 1024);
 assert.equal(f.budget.peakPendingBytes, f.piece.length);
 assert.equal(f.budget.pendingBytes, 0);
});

test('a failed hash can be discarded without writes and cancellation releases write budget', async () => {
 const f = fixture();
 const { hash } = await verify(f);
 assert.notEqual(hash, 'bad hash');
 assert.equal(f.writes(), 0);
 const next = fixture();
 const { write } = await verify(next);
 next.torrent.destroyed = true;
 await assert.rejects(new Promise((resolve, reject) => write(error => error ? reject(error) : resolve())), /closed/);
 assert.equal(next.writes(), 0);
 assert.equal(next.budget.pendingBytes, 0);
});
