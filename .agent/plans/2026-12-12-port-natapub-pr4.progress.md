# Progress — 2026-12-12-port-natapub-pr4

- T1.1: complete (Repository.otherLists/removeFromFolder, HomeData.lists in home.json, Home rows after the wishlist with «Убрать из «X»»; ListsAndBestTest otherFolders_* + oldCacheWithoutNewFields_stillLoads_R6 green; R4/R6 guards green)
- T1.2: complete (Repository.listsFor/setInList; Home «Списки…» in every long-press menu, title-card wishlist button opens the picker when >1 folder; tests listsFor_wishlistFirst_spareOnlyWhileIn, setInList_togglesAnyFolder green)
- T1.3: complete (KinopubService.items + fake, Repository.goodRecent/goodRecentFilter, «Лучшее за 2 года» last row; tests goodRecentFilter_rules, goodRecent_queriesAndPages, goodRecent_conditionsRefused_retriesWithout green; conditions[]/sort UNVERIFIED live — no live calls allowed)
- T1.5: complete (DetailsScreen EpisodeStill row replaces EpisodeRow + legend; season chips untouched; assembleRelease builds; not checked on a TV — adb unreachable)
- T1.4: complete (docs architecture/README/kinopub-api; ./gradlew test :app:assembleRelease green, 36 tests; pushed with scripts/release.sh → v0.3.14 https://github.com/deetan/denopub/releases/tag/v0.3.14; not deployed over adb — TV unreachable, self-update delivers)
