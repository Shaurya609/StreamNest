'use strict';
const { createHash } = require('crypto');
const { contiguous } = require('./streamnest-piece-memory');
const { state: hashBudget } = require('./streamnest-piece-hash');
const batchSize = 256 * 1024;

function filePlan(store, index, length) {
 const targets = store.chunkMap[index];
 if (store.closed || !targets?.length) return null;
 let end = 0;
 for (const target of targets) {
  if (target.from !== end || target.to <= end || target.to > length) return null;
  end = target.to;
 }
 return end === length ? targets : null;
}

async function writeBlocks(store, targets, blocks, cancelled) {
 const buffer = Buffer.allocUnsafe(batchSize);
 let blockIndex = 0;
 let blockOffset = 0;
 for (const target of targets) {
  if (cancelled() || store.closed) throw new Error('Torrent storage closed');
  const file = await new Promise((resolve, reject) => {
   target.file.open((error, result) => error ? reject(error) : resolve(result));
  });
  for (let position = target.from; position < target.to;) {
   if (cancelled() || store.closed) throw new Error('Torrent storage closed');
   const size = Math.min(batchSize, target.to - position);
   for (let copied = 0; copied < size;) {
    const block = blocks[blockIndex];
    const take = Math.min(size - copied, block.length - blockOffset);
    block.copy(buffer, copied, blockOffset, blockOffset + take);
    copied += take;
    blockOffset += take;
    if (blockOffset === block.length) {
     blocks[blockIndex++] = null;
     blockOffset = 0;
    }
   }
   await new Promise((resolve, reject) => {
    file.write(target.offset + position - target.from, buffer.subarray(0, size),
     error => error ? reject(error) : resolve());
   });
   position += size;
  }
 }
}

function install(torrent, budget) {
 const outer = torrent.store;
 const wrapper = outer.store;
 const cache = wrapper?.cache;
 const store = cache ? wrapper.store : wrapper;
 if (!store || store !== torrent.streamnestFileStore || !Number.isFinite(store.length)) return;
 torrent.streamnestVerifyPiece = function verify(index, piece, callback) {
  if (piece.length < 1024 * 1024 || contiguous(piece)) return false;
  const blocks = piece._buffer;
  const targets = filePlan(store, index, piece.length);
  if (!targets || !blocks || blocks.length !== piece._chunks || piece._buffered !== piece._chunks) return false;
  let length = 0;
  for (const block of blocks) {
   if (!Buffer.isBuffer(block) || block.length === 0) return false;
   length += block.length;
  }
  if (length !== piece.length) return false;
  piece._buffer = null;
  piece._cancellations = null;
  piece.sources = null;
  piece._flushed = true;
  hashBudget.pendingBytes += piece.length;
  hashBudget.peakPendingBytes = Math.max(hashBudget.peakPendingBytes, hashBudget.pendingBytes);
  const hash = createHash('sha1');
  let cursor = 0;
  function step() {
   if (torrent.destroyed) {
    hashBudget.pendingBytes -= piece.length;
    return;
   }
   let bytes = 0;
   while (cursor < blocks.length && bytes < batchSize) {
    const block = blocks[cursor++];
    hash.update(block);
    bytes += block.length;
   }
   if (cursor < blocks.length) {
    setImmediate(step);
    return;
   }
   hashBudget.pendingBytes -= piece.length;
   callback(hash.digest('hex'), done => {
    cache?.remove(index);
    budget.pendingBytes += piece.length;
    budget.peakPendingBytes = Math.max(budget.peakPendingBytes, budget.pendingBytes);
    const settled = error => {
     budget.pendingBytes -= piece.length;
     done(error);
    };
    writeBlocks(store, targets, blocks, () => torrent.destroyed).then(
     () => settled(null), settled
    );
   });
  }
  setImmediate(step);
  return true;
 };
}

module.exports = { install };
