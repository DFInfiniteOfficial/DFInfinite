#pragma once
// PERF P7: a small persistent worker pool for data-parallel per-frame jobs (prop culling). run(count, fn) calls fn(i) for
// every i in [0, count) on the workers and the calling thread and returns when all calls finished. Results must be written
// to per-job slots (the caller merges them in job order, so the outcome never depends on scheduling). The first exception
// thrown by a job is rethrown on the calling thread. Idle workers sleep on a condition variable (no spinning).
#include <algorithm>
#include <atomic>
#include <condition_variable>
#include <exception>
#include <functional>
#include <mutex>
#include <thread>
#include <vector>
namespace df64 {
class JobPool {
    std::vector<std::thread> threads_;std::mutex mutex_;std::condition_variable wake_,done_;
    std::atomic<const std::function<void(size_t)>*> fn_{nullptr};std::atomic<size_t> count_{0},next_{0};
    size_t active_=0;uint64_t generation_=0;bool stop_=false;std::exception_ptr error_;
    void work(){for(;;){const size_t i=next_.fetch_add(1);if(i>=count_.load())break;const auto* fn=fn_.load();if(!fn)break;
        try{(*fn)(i);}catch(...){std::lock_guard<std::mutex> lock(mutex_);if(!error_)error_=std::current_exception();}}}
    void loop(){uint64_t seen=0;for(;;){{std::unique_lock<std::mutex> lock(mutex_);wake_.wait(lock,[&]{return stop_||generation_!=seen;});if(stop_)return;seen=generation_;++active_;}
        work();{std::lock_guard<std::mutex> lock(mutex_);if(--active_==0)done_.notify_all();}}}
public:
    // workers = 0: everything runs on the calling thread.
    explicit JobPool(size_t workers){for(size_t i=0;i<workers;++i)threads_.emplace_back([this]{loop();});}
    ~JobPool(){{std::lock_guard<std::mutex> lock(mutex_);stop_=true;}wake_.notify_all();for(auto& t:threads_)t.join();}
    JobPool(const JobPool&)=delete;JobPool& operator=(const JobPool&)=delete;
    size_t workers()const{return threads_.size();}
    static size_t defaultWorkers(){const unsigned hw=std::thread::hardware_concurrency();return hw>3?std::min<size_t>(hw-2,6):0;}
    void run(size_t count,const std::function<void(size_t)>& fn){
        if(!count)return;if(threads_.empty()||count==1){for(size_t i=0;i<count;++i)fn(i);return;}
        {std::lock_guard<std::mutex> lock(mutex_);error_=nullptr;fn_=&fn;next_=0;count_=count;++generation_;}
        wake_.notify_all();work();
        std::exception_ptr error;
        {std::unique_lock<std::mutex> lock(mutex_);done_.wait(lock,[&]{return active_==0;});fn_=nullptr;count_=0;error=error_;error_=nullptr;}
        if(error)std::rethrow_exception(error);
    }
};
}
