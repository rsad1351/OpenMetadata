/*
 *  Copyright 2024 Collate.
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
import { useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import { getLanguageDirection } from '../utils/i18next/i18nextUtil';

export const useGridLayoutDirection = (isLoading = false) => {
  const { i18n } = useTranslation();

  const direction = getLanguageDirection(i18n);

  useEffect(() => {
    if (isLoading) {
      return;
    }

    // Grid coordinates stay physical while each widget follows the locale.
    document.querySelectorAll('.react-grid-layout').forEach((grid) => {
      grid.setAttribute('dir', 'ltr');
      grid.querySelectorAll(':scope > .react-grid-item').forEach((item) => {
        item.setAttribute('dir', direction);
      });
    });
  }, [direction, isLoading]);
};
