import { withReview } from '../../core/reviewStateOps';
import { ReviewStore } from '../../core/storage/reviewStore';

// Child process of the "concurrent updates" test: argv = file, worker name, number of updates.
const [file, name, count] = process.argv.slice(2);
const store = new ReviewStore(file);
for (let i = 0; i < Number(count); i++) {
    store.update((state) => withReview(state, `branch-${name}-${i}`, 't'));
}
