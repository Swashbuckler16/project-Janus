"""
Project Janus - Adversarial PIN Enumeration Strategies
Provides sequential, empirical frequency-ranked dictionary (DataGenetics top PINs,
keypad patterns, birth years), and concurrent burst-flood stress testing.
"""

from concurrent.futures import ThreadPoolExecutor, as_completed
import random
from typing import Callable, Iterable, Iterator, List, Optional

# Empirically most frequent 4-digit PINs (DataGenetics / leaked credential studies)
TOP_LEAKED_PINS = [
    "1234", "1111", "0000", "1212", "7777", "1004", "2000", "4444", "2222", "6969",
    "9999", "3333", "5555", "6666", "1122", "1313", "8888", "4321", "2001", "1010",
    "0909", "2580", "0007", "1818", "1230", "1984", "1986", "1987", "1985", "1988",
    "1990", "1991", "1992", "1993", "1994", "1995", "1996", "1997", "1998", "1999",
    "2002", "2003", "2004", "2005", "2006", "2007", "2008", "2009", "2010", "2020",
    "2021", "2022", "2023", "2024", "2025", "2026",
    # Keypad geometric patterns & ascending/descending runs
    "1470", "3690", "1590", "0852", "1379", "9876", "5678", "2345", "3456", "4567",
    "6789", "0123", "3210", "8765", "7654", "6543", "5432", "2468", "1357", "0246",
    # Popular couples / repeated pairs
    "0101", "0202", "0303", "0404", "0505", "0606", "0707", "0808", "1414", "1515",
    "1616", "1717", "1919", "2121", "2323", "2424", "2525", "2626", "2727", "2828",
    "2929", "3131", "3434", "4141", "4242", "4545", "5050", "5151", "5656", "6161",
    "7171", "8080", "8181", "9090", "9191", "0042", "1337", "3141", "2718"
]


def sequential_pins(start: int = 0, end: int = 9999) -> Iterator[str]:
    """Yields zero-padded 4-digit PINs in ascending order."""
    for number in range(start, end + 1):
        yield f"{number:04d}"


def dictionary_pins(
    include_birth_years: bool = True,
    fallback_sequential: bool = False,
    start: int = 0,
    end: int = 9999
) -> Iterator[str]:
    """
    Yields high-probability human-chosen PINs first (frequency-ranked leaked PINs,
    keypad patterns, birth years 1950-2026) without duplicates.
    """
    seen = set()

    for pin in TOP_LEAKED_PINS:
        if pin not in seen:
            seen.add(pin)
            yield pin

    if include_birth_years:
        for year in range(2026, 1949, -1):
            pin = f"{year:04d}"
            if pin not in seen:
                seen.add(pin)
                yield pin

    if fallback_sequential:
        for pin in sequential_pins(start, end):
            if pin not in seen:
                seen.add(pin)
                yield pin


def random_sample_pins(count: int, seed: Optional[int] = None) -> List[str]:
    """Generates a deterministic or random sample of unique 4-digit PINs."""
    rng = random.Random(seed)
    capped = min(max(0, count), 10000)
    return [f"{n:04d}" for n in rng.sample(range(10000), capped)]


def run_concurrent_burst(
    pins: Iterable[str],
    probe_fn: Callable[[str], Optional[dict]],
    workers: int = 8
) -> List[tuple]:
    """
    Fires candidate PINs concurrently across a thread pool to stress-test
    server TokenBucket thread-safety and HTTP 429 burst absorption.

    Returns a list of (pin, result_dict_or_none) tuples in completion order.
    """
    pin_list = list(pins)
    if not pin_list:
        return []

    max_workers = max(1, min(workers, len(pin_list)))
    outcomes = []

    with ThreadPoolExecutor(max_workers=max_workers) as executor:
        future_map = {executor.submit(probe_fn, pin): pin for pin in pin_list}
        for future in as_completed(future_map):
            pin = future_map[future]
            try:
                result = future.result()
            except Exception:
                result = None
            outcomes.append((pin, result))

    return outcomes
