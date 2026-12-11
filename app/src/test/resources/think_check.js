// Prints the gateway's split of a saved model reply: node think_check.js <aura_gateway.js> <reply.txt>
const fs = require('fs');
const gw = require(process.argv[2]);
const text = fs.readFileSync(process.argv[3], 'utf8');
const r = gw.splitThink(text);
console.log(JSON.stringify({ answer: r.answer, think: r.think, faked: gw.fakedResult(text) }));
