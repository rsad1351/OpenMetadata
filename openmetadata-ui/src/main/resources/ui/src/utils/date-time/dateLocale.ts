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

import i18next from 'i18next';
import { DateTime } from 'luxon';
import { SupportedLocales } from '../i18next/LocalUtil.interface';

// Use only for display. Keep ISO strings and API fields in their original calendar.
export const isPersianDateLocale = (language = i18next.language) =>
  language === SupportedLocales.Persian || language === 'fa-IR';

export const getDateLocale = (language = i18next.language) =>
  isPersianDateLocale(language) ? 'fa-IR-u-ca-persian-nu-arabext' : language;

// For display labels only. Never change stored ISO values or filter boundaries.
export const localizeIsoDays = (label: string) => {
  if (!isPersianDateLocale()) {
    return label;
  }

  return label.replace(/\b\d{4}-\d{2}-\d{2}(?=T|\b)/g, (iso) => {
    const date = DateTime.fromISO(iso, {
      zone: 'utc',
      locale: getDateLocale(),
    });

    return date.isValid ? date.toFormat('yyyy-MM-dd') : iso;
  });
};
