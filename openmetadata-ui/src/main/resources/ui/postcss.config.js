/*
 *  Copyright 2022 Collate.
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *  http://www.apache.org/licenses/LICENSE-2.0
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */

const inlineSide = { left: 'start', right: 'end' };

// Logical properties follow the closest dir, including portals and nested LTR
// editors. Keep physical coordinates for transforms and drag/drop libraries.
const logicalLayout = {
  postcssPlugin: 'om-logical-layout',
  Once(root, { result }) {
    const file = (result.opts.from || '').replace(/\\/g, '/');

    if (!/(^|\/)src\//.test(file) || file.includes('node_modules/')) {
      return;
    }

    root.walkRules((rule) => {
      if (/ql-|monaco-|CodeMirror|react-flow|react-grid-|\[dir|\b(rtl|ltr)\b/.test(rule.selector)) {
        return;
      }

      rule.each((decl) => {
        if (decl.type !== 'decl') {
          return;
        }

        const { prop, value } = decl;

        if (prop === 'text-align' && /^(left|right)$/.test(value)) {
          decl.value = inlineSide[value];
        } else if (prop === 'float' && /^(left|right)$/.test(value)) {
          decl.value = 'inline-' + inlineSide[value];
        } else {
          decl.prop = prop.replace(
            /^(margin|padding|scroll-margin|scroll-padding|border)-(left|right)(?=-|$)/,
            (_, name, side) => name + '-inline-' + inlineSide[side]
          );
        }
      });
    });
  },
};

module.exports = {
  plugins: [logicalLayout, require('autoprefixer')],
};
